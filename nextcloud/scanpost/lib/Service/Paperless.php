<?php
namespace OCA\Scanpost\Service;
use OCP\IAppConfig;
use RuntimeException;
final class Paperless {
    public function __construct(private IAppConfig $config) {}
    public function setting(string $key): string {
        $value = $this->config->getValueString('scanpost', $key, '');
        if ($value === '') throw new RuntimeException("Missing DigitalReceipts setting $key");
        return $value;
    }
    public function call(string $path, bool $binary=false): mixed {
        $base = rtrim($this->setting('paperless'),'/');
        $url = parse_url($base);
        if (!str_starts_with($base,'https://') || empty($url['host']) || isset($url['user']) ||
            preg_match('~[\x00-\x20\x7f?#\\\\]~',$base) || !str_starts_with($path,'/api/'))
            throw new RuntimeException('Invalid API URL');
        $ch = curl_init($base.$path);
        curl_setopt_array($ch, [
            CURLOPT_RETURNTRANSFER=>true, CURLOPT_CONNECTTIMEOUT=>10,
            CURLOPT_TIMEOUT=>120, CURLOPT_FOLLOWLOCATION=>false, CURLOPT_PROTOCOLS=>CURLPROTO_HTTPS,
            CURLOPT_HTTPHEADER=>['Authorization: Token '.$this->setting('token'),'Accept: application/json; version=10','Content-Type: application/json'],
        ]);
        $result = curl_exec($ch);
        $code = curl_getinfo($ch,CURLINFO_RESPONSE_CODE);
        if ($result === false || $code < 200 || $code >= 300) throw new RuntimeException("Paperless GET returned HTTP $code");
        return $binary || $result === '' ? $result : json_decode($result,true,512,JSON_THROW_ON_ERROR);
    }
}
