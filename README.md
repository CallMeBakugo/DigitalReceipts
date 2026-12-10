<img src="docs/launcher.png" alt="DigitalReceipts Android launcher icon" width="104" height="104">

# DigitalReceipts

DigitalReceipts is a native Android scanner for a Paperless-ngx OCR server and a Nextcloud archive. The camera writes into the app’s private storage. After taking a photo or choosing images, drag the crop edges or corners around each receipt and tap **Add page**. The crop starts at the full image. DigitalReceipts reads the selection from the original before resizing it for the PDF. Selected images are imported in picker order. Each image becomes one PDF page. Capture in the app when you want the only lasting file to be the OCR PDF on Nextcloud. Previously saved gallery images remain under your control.

## From camera to searchable PDF

Install the [server integration](#server-installation) first if you run the archive. A phone user needs the Paperless HTTPS address, a dedicated account token and access to the destination Nextcloud account. DigitalReceipts queues a multi-page PDF even when the phone is offline.

## Use on GrapheneOS

1. Requires Android 13 or newer. Download the signed APK from [GitHub Releases](https://github.com/CallMeBakugo/DigitalReceipts/releases/latest), or paste `https://github.com/CallMeBakugo/DigitalReceipts` into **Add App** in Obtainium to receive updates. On GrapheneOS, allow DigitalReceipts network access.
2. Open **Connection**. Enter your Paperless HTTPS address and the API token for the dedicated `scanpost-mobile` account. On the Docker host, run `sh server/show-phone-token.sh` to retrieve the token for the phone. Android Keystore protects the saved credential. No Google Play services are needed.
3. Choose **Scan a page** or **Add images**. Add more pages in document order, tap a thumbnail to review, then enter a title and optional comma-separated tags.
4. Tap **Send to inbox**. Close the app if desired. The outbox survives offline use and restarts. Android retries when network access is available. Force-stopping the app pauses Android jobs until the app is reopened.
5. Find the finished PDF under **Scans → Inbox** in Nextcloud. Use global search and look under **Scanned documents** for matches in titles, tags or OCR text. Tags are preserved in the filename and DigitalReceipts’s private search index. Moving or renaming a PDF within the account normally preserves its file ID and search link.

## File lifetime

- Queuing atomically transfers the draft into a private PDF outbox and removes DigitalReceipts's page images. After a matching Paperless consumption task succeeds, DigitalReceipts removes the queued PDF on its next check. Failure or a missing receipt keeps the PDF available for review. Open **History** to see the title, confirmation time and server for deliveries confirmed on this phone. Clear one entry or the entire list locally. On upgrade from 1.1, the last saved delivery title is carried forward. The main screen shows the configured server and the Paperless username verified with its token. The last verified username is available offline.
- Paperless applies the dedicated routing tag and runs its ordinary OCR pipeline. The Nextcloud cron worker accepts only the configured owner, routing tag, and DigitalReceipts-generated original filename. Multi-version documents are held for review.
- The exporter requires extracted text and a distinct Paperless archive, verifies its published checksum and size, saves it through Nextcloud Files, then reads it back and checks SHA-256. It records the Nextcloud file ID and rechecks the source revision before deleting the single Paperless document and purging that exact trash ID. A mismatch or missing archive leaves the source available. A completely blank or illegible scan can need review in Paperless.
- Nextcloud keeps one PDF and a database search index. Paperless retains normal task history and its own service data. Existing documents, backups, and other users’ files are outside the mobile workflow. A device must reconnect to finish its local cleanup.
- If a queued PDF shows a missing receipt, search Nextcloud and Paperless first. Use **Clear copy** if you find the delivered scan. Use **Retry upload** if delivery failed. Server-side holds appear in the Nextcloud log under the `scanpost` app ID.

## Server installation

The included integration targets Nextcloud 35 and Paperless-ngx 3.5 (REST API v10). Both Nextcloud web and cron containers must share the app directory. No Docker socket is mounted into a service. The companion runs through the existing Nextcloud background-job scheduler. With a five-minute cron, a successful scan generally appears at the next tick.

Copy `nextcloud/scanpost` into Nextcloud’s `custom_apps` directory. On the Docker host, enable it and run the provisioning helper with the destination Nextcloud user and Paperless address.

```sh
docker exec -u www-data nextcloud-app php occ app:enable scanpost
python3 server/provision.py NEXTCLOUD_USER https://paperless.example.com
```

Existing dedicated accounts need the Paperless **UI settings → View** permission to display the username.

The helper uses the `paperless` and `nextcloud-app` container names. It creates the non-admin service user and routing tag, stores its token as a sensitive Nextcloud app setting, and starts with source cleanup disabled. Run the DigitalReceipts cron job with an image-only disposable scan. After verifying the archived PDF through Nextcloud, enable cleanup.

```sh
docker exec -u www-data nextcloud-app php occ config:app:set scanpost cleanup --value=enabled
```

To suspend future Paperless deletions, set the same value to `disabled`. To display the pairing token privately on the Docker host, run `sh server/show-phone-token.sh`. Back up the Nextcloud database together with the files to preserve the search index and delivery receipts.

## Android build

The Android app uses the platform camera, file picker, graphics and job scheduler APIs. It has no third-party mobile SDK dependencies. Use JDK 17 or newer, Android SDK Platform 36, Build Tools 36.0.0 and Info-ZIP. From the repository root, set `ANDROID_HOME` to the SDK directory and run the following.

```sh
export ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
export BUILD_TOOLS="$ANDROID_HOME/build-tools/36.0.0"
android/build.sh --unsigned "$PWD/DigitalReceipts-unsigned.apk"
```

For an installable signed build, set `SCANPOST_KEYSTORE` to your keystore and `SCANPOST_SIGN_PASS` to its password in your local environment. Run `android/build.sh "$PWD/DigitalReceipts.apk"`. Keep the signing key for in-place updates.
