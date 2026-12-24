<?php
namespace OCA\Scanpost\BackgroundJob;
use OCA\Scanpost\Service\Paperless;
use OCP\AppFramework\Utility\ITimeFactory;
use OCP\BackgroundJob\TimedJob;
use OCP\Files\{File,Folder,IRootFolder};
use OCP\IDBConnection;
use Psr\Log\LoggerInterface;
use RuntimeException;
use Throwable;

// Only fixed archive diagnostics may go to the server log.
final class ArchiveHold extends RuntimeException {}

final class Archive extends TimedJob {
    public function __construct(ITimeFactory $time, private Paperless $api, private IRootFolder $root,
                                private IDBConnection $db, private LoggerInterface $log) {
        parent::__construct($time);
        $this->setInterval(60);
        $this->setAllowParallelRuns(false);
    }
    protected function run($argument): void {
        $this->sweep();
    }
    public function sweep(): void {
        // Drop text for permanently removed files, including children of removed folders.
        $q = $this->db->getQueryBuilder();
        $missing = $q->select('a.scan','a.done')->from('scanpost_archive','a')
            ->leftJoin('a','filecache','f',$q->expr()->eq('a.fileid','f.fileid'))
            ->where($q->expr()->isNull('f.fileid'))
            ->andWhere($q->expr()->orX($q->expr()->eq('a.done',$q->createNamedParameter(1)),
                                       $q->expr()->neq('a.searchtext',$q->createNamedParameter(''))))
            ->setMaxResults(100)->executeQuery()->fetchAll();
        foreach ($missing as $item) {
            $drop = $this->db->getQueryBuilder();
            // Pending receipts must survive to prevent re-export and require file verification before cleanup.
            if ((int)$item['done'] === 1) $drop->delete('scanpost_archive');
            else $drop->update('scanpost_archive')->set('searchtext',$drop->createNamedParameter(''));
            $drop->where($drop->expr()->eq('scan',$drop->createNamedParameter($item['scan'])))->executeStatement();
        }
        $marker = (int)$this->api->setting('marker');
        $ids = [];
        for ($page=1; ; ++$page) {
            $list = $this->api->call("/api/documents/?tags__id__all=$marker&page_size=50&page=$page");
            foreach ($list['results'] as $doc) $ids[] = (int)$doc['id'];
            if (empty($list['next'])) break;
        }
        foreach (array_unique($ids) as $id) {
            try { $this->process($id); }
            catch (Throwable $error) {
                $this->log->error("DigitalReceipts held document {id}: {reason}", ['app'=>'scanpost','id'=>$id,'reason'=>$error instanceof ArchiveHold ? $error->getMessage() : 'Archive operation failed']);
            }
        }
    }
    private function eligible(array $doc): ?string {
        if ((int)$doc['owner'] !== (int)$this->api->setting('owner') ||
            !in_array((int)$this->api->setting('marker'), $doc['tags'], true) ||
            !preg_match('/^scanpost-([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})\.pdf$/D', $doc['original_file_name'] ?? '', $m)) return null;
        if ($doc['root_document'] !== null || count($doc['versions']) !== 1 || $doc['mime_type'] !== 'application/pdf')
            throw new ArchiveHold('Document has changed type or has additional versions');
        return $m[1];
    }
    private function receipt(int $id): ?array {
        $q = $this->db->getQueryBuilder();
        return $q->select('*')->from('scanpost_archive')->where($q->expr()->eq('doc',$q->createNamedParameter($id)))->executeQuery()->fetch() ?: null;
    }
    private function inbox(Folder $folder): Folder {
        foreach (['Scans','Inbox'] as $name) {
            $folder = $folder->nodeExists($name) ? $folder->get($name) : $folder->newFolder($name);
            if (!($folder instanceof Folder) || $folder->isShared()) throw new ArchiveHold('Inbox must be a private folder');
        }
        return $folder;
    }
    private function archive(array $doc, string $scan, Folder $home): array {
        $id = (int)$doc['id'];
        $meta = $this->api->call("/api/documents/$id/metadata/");
        if (!$meta['has_archive_version'] || trim($doc['content']) === '' || !$meta['archive_checksum'])
            throw new ArchiveHold('Waiting for a searchable OCR archive');
        $pdf = $this->api->call("/api/documents/$id/download/", binary: true);
        $algorithm = match(strlen($meta['archive_checksum'])) {32=>'md5', 40=>'sha1', 64=>'sha256', default=>throw new ArchiveHold('Unknown Paperless checksum')};
        if (!str_starts_with($pdf,'%PDF-') || strlen($pdf) !== (int)$meta['archive_size'] ||
            !hash_equals($meta['archive_checksum'],hash($algorithm,$pdf))) throw new ArchiveHold('OCR archive failed verification');
        $digest = hash('sha256',$pdf);
        $tags = [];
        foreach ($doc['tags'] as $tag) {
            if ($tag != $this->api->setting('marker')) $tags[] = $this->api->call('/api/tags/'.(int)$tag.'/')['name'];
        }
        $title = $doc['title'] ?: 'Scan';
        $stem = $title.($tags ? ' ['.implode(', ',$tags).']' : '');
        $stem = trim(preg_replace('~[\p{C}/\\\\<>:"|?*]+~u',' ', $stem)," .");
        $name = substr($doc['added'],0,10).' - '.mb_strcut($stem,0,190,'UTF-8').' ('.$id.').pdf';
        $folder = $this->inbox($home);
        $file = $folder->nodeExists($name) ? $folder->get($name) : $folder->newFile($name,$pdf);
        unset($pdf);
        $this->verify($file,$digest);
        $values = ['scan'=>$scan,'doc'=>$id,'uid'=>$this->api->setting('destination'),'fileid'=>$file->getId(),
                   'digest'=>$digest,'revision'=>$doc['modified'],'searchtext'=>$title."\n".implode(', ',$tags)."\n".$doc['content'],'done'=>0];
        $q = $this->db->getQueryBuilder();
        $q->insert('scanpost_archive');
        foreach ($values as $key=>$value) $q->setValue($key,$q->createNamedParameter($value));
        $q->executeStatement();
        return $values;
    }
    private function verify($file,string $expected): void {
        if (!($file instanceof File)) throw new ArchiveHold('Archived file missing');
        $stream = $file->fopen('rb');
        if (!is_resource($stream)) throw new ArchiveHold('Cannot read archive');
        try {
            $hash = hash_init('sha256');
            hash_update_stream($hash,$stream);
            if (!hash_equals($expected, hash_final($hash))) throw new ArchiveHold('Nextcloud checksum mismatch');
        } finally { fclose($stream); }
    }
    private function process(int $id): void {
        if ($this->receipt($id)) return;
        $doc = $this->api->call("/api/documents/$id/");
        if (!($scan = $this->eligible($doc))) return;
        $this->archive($doc,$scan,$this->root->getUserFolder($this->api->setting('destination')));
    }

    // Only the Docker host can run the second, Paperless-side verification and removal.
    public function pendingCleanup(): array {
        if (PHP_SAPI !== 'cli' || $this->api->setting('cleanup') !== 'enabled') return [];
        $q = $this->db->getQueryBuilder();
        return $q->select('doc')->from('scanpost_archive')
            ->where($q->expr()->eq('done',$q->createNamedParameter(0)))
            ->andWhere($q->expr()->neq('searchtext',$q->createNamedParameter('')))
            ->executeQuery()->fetchAll();
    }

    public function checkCleanup(int $id): array {
        if (PHP_SAPI !== 'cli' || $this->api->setting('cleanup') !== 'enabled')
            throw new ArchiveHold('Cleanup disabled');
        $record = $this->receipt($id);
        if (!$record || (int)$record['done'] !== 0 || $record['uid'] !== $this->api->setting('destination'))
            throw new ArchiveHold('Missing or mismatched receipt');
        $home = $this->root->getUserFolder($record['uid']);
        $this->verify($home->getFirstNodeById((int)$record['fileid']),$record['digest']);
        $doc = $this->api->call("/api/documents/$id/");
        if ((int)$doc['id'] !== $id || $this->eligible($doc) !== $record['scan'] || $doc['modified'] !== $record['revision'])
            throw new ArchiveHold('Paperless changed after export');
        return ['doc'=>$id,'owner'=>(int)$doc['owner'],'marker'=>(int)$this->api->setting('marker'),
                'scan'=>$record['scan'],'digest'=>$record['digest'],'revision'=>$record['revision']];
    }

    public function finishCleanup(array $receipt): void {
        if (PHP_SAPI !== 'cli') throw new ArchiveHold('Host cleanup only');
        $q = $this->db->getQueryBuilder();
        $q->update('scanpost_archive')->set('done',$q->createNamedParameter(1))
            ->where($q->expr()->eq('done',$q->createNamedParameter(0)));
        foreach (['doc','scan','digest','revision'] as $field)
            $q->andWhere($q->expr()->eq($field,$q->createNamedParameter($receipt[$field])));
        if ($q->executeStatement() !== 1) throw new ArchiveHold('Receipt changed during cleanup');
    }
}
