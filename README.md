<img src="docs/launcher.png" alt="DigitalReceipts Android launcher icon" width="104" height="104">

# DigitalReceipts

DigitalReceipts is a native Android scanner for a Paperless-ngx OCR server and a Nextcloud archive. The camera writes into the app’s private storage. After taking a photo or choosing images, drag the crop edges or corners around each receipt and tap **Add page**. The crop starts at the full image. DigitalReceipts reads the selection from the original before resizing it for the PDF. Selected images are imported in picker order. Each image becomes one PDF page. Capture in the app when you want the only lasting file to be the OCR PDF on Nextcloud. Previously saved gallery images remain under your control.

## From camera to searchable PDF

Install the [server integration](#server-installation) first if you run the archive. A phone user needs the Paperless HTTPS address, a dedicated account token and access to the destination Nextcloud account. Verify the account online once before queuing scans offline. Finish any uploads from 1.2 or earlier before upgrading. Older outbox entries have no verified account ID and cannot be retried safely.

## Use on GrapheneOS

1. Requires Android 13 or newer. Download the signed APK from [GitHub Releases](https://github.com/CallMeBakugo/DigitalReceipts/releases/latest), or paste `https://github.com/CallMeBakugo/DigitalReceipts` into **Add App** in Obtainium to receive updates. On GrapheneOS, allow DigitalReceipts network access.
2. Open **Connection**. Enter your Paperless HTTPS address and the API token for the dedicated `scanpost-mobile` account. On the Docker host, run `sh server/show-phone-token.sh` to retrieve the token for the phone. Android Keystore protects the saved credential. No Google Play services are needed.
3. Choose **Scan a page** or **Add images**. Add more pages in document order, tap a thumbnail to review, then enter a title and optional comma-separated tags.
4. Tap **Send to inbox**. Close the app if desired. The outbox survives offline use and restarts. Android retries when network access is available. Force-stopping the app pauses Android jobs until the app is reopened.
5. Find the finished PDF under **Scans → Inbox** in Nextcloud. Use global search and look under **Scanned documents** for matches in titles, tags or OCR text. Tags are preserved in the filename and DigitalReceipts’s private search index. Moving or renaming a PDF within the account normally preserves its file ID and search link.

## File lifetime

- Queuing atomically transfers the draft into a private PDF outbox and removes DigitalReceipts's page images. After a matching Paperless consumption task succeeds, DigitalReceipts removes the queued PDF on its next check. Failure or a missing receipt keeps the PDF available for review. Open **History** to see the title, confirmation time and server for deliveries confirmed on this phone. Clear one entry or the entire list locally. On upgrade from 1.1, the last saved delivery title is carried forward. The main screen shows the configured server and the Paperless username verified with its token. The last verified username is available offline.
- Paperless applies the dedicated routing tag and runs its ordinary OCR pipeline. The Nextcloud cron worker accepts only the configured owner, routing tag, and DigitalReceipts-generated original filename. Multi-version documents are held for review.
- The exporter requires extracted text and a distinct Paperless archive, verifies its published checksum and size, saves it through Nextcloud Files, then reads it back and checks SHA-256. It records the Nextcloud file ID. By default, Paperless keeps the source. Optional cleanup on the Docker host rechecks the file, source revision, and archive digest before removing that single document and purging its exact trash ID. A mismatch or missing archive leaves the source available. A completely blank or illegible scan can need review in Paperless.
- Nextcloud keeps one PDF and a database search index. Paperless retains normal task history and its own service data. Existing documents, backups, and other users’ files are outside the mobile workflow. A device must reconnect to finish its local cleanup.
- If a queued PDF shows a missing receipt, search Nextcloud and Paperless first. Use **Clear copy** if you find the delivered scan. Use **Retry upload** if delivery failed. Server-side holds appear in the Nextcloud log under the `scanpost` app ID.

## Server installation

The included integration targets Nextcloud 35 and Paperless-ngx 3.5 (REST API v10). Both Nextcloud web and cron containers must share the app directory. No Docker socket is mounted into a service. The companion runs through the existing Nextcloud background-job scheduler. With a five-minute cron, a successful scan generally appears at the next tick.

Copy `nextcloud/scanpost` into Nextcloud’s `custom_apps` directory. On the Docker host, enable it and run the provisioning helper with the destination Nextcloud user and Paperless address.

```sh
docker exec -u www-data nextcloud-app php occ app:enable scanpost
python3 server/provision.py NEXTCLOUD_USER https://paperless.example.com
```

The helper uses the `paperless` and `nextcloud-app` container names. It creates the routing tag and the dedicated `scanpost-mobile` account. Nextcloud stores the same token in a sensitive app setting for reading documents and tags. The phone can add scans and tags and read visible documents, tags, tasks, and account details. Neither client needs document deletion permission. Keep unrelated documents private in Paperless.

**Upgrading the server** — Pause optional cleanup and finish pending deliveries. Update the Nextcloud app files, then rerun the provisioning command with the same destination and server. Verify the address first. Provisioning replaces the dedicated account’s permissions, rotates its token on every run, and disables cleanup. Remove group memberships from this service account first. Pair the phone again using `sh server/show-phone-token.sh` privately on the Docker host. Updating the APK alone leaves the old permissions in place.

### Optional source cleanup

The Nextcloud cron job handles archiving. Automatic removal now requires a separate Docker-host job. Test with a disposable scan on an isolated installation before enabling deletion. Verify the PDF in Nextcloud and back up both the database and files. Enabling cleanup includes **all eligible pending receipts**, including older scans.

```sh
docker exec -u www-data nextcloud-app php occ config:app:set scanpost cleanup --value=enabled
python3 server/cleanup.py
```

The default run only reports verified IDs. Inspect them before scheduling `python3 /absolute/path/to/server/cleanup.py --apply` on the Docker host after archiving. This permanently removes verified originals from Paperless. Protect the script like any job with Docker access. To stop future removals, disable the host job and set the Nextcloud setting back to `disabled`. A missing file, changed revision, extra version, or failed verification requires manual review. A pre-existing trash entry is never purged by this job.

Run the isolated server tests with `python3 -B -m unittest discover -s server`. They use synthetic receipts and require no containers.

## Android build

The Android app uses the platform camera, file picker, graphics and job scheduler APIs. It has no third-party mobile SDK dependencies. Use JDK 17 or newer, Android SDK Platform 36, Build Tools 36.0.0 and Info-ZIP. From the repository root, set `ANDROID_HOME` to the SDK directory and run the following.

```sh
export ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
export BUILD_TOOLS="$ANDROID_HOME/build-tools/36.0.0"
android/build.sh --unsigned "$PWD/DigitalReceipts-unsigned.apk"
```

For an installable signed build, set `SCANPOST_KEYSTORE` to your keystore and `SCANPOST_SIGN_PASS` to its password in your local environment. Run `android/build.sh "$PWD/DigitalReceipts.apk"`. Keep the signing key for in-place updates.
