# Document Manager

Android app: capture with the phone camera or an eSCL scanner, sort with AI, file into a library: a folder on the phone, a WebDAV or SMB share, or Paperless-ngx (2.19 or newer). Jetpack Compose, Material 3, `minSdk = 28`, `targetSdk = 36`.

## Layout

Follow dependency direction strictly; `core` never imports Android or UI code.

- `core` (Kotlin/JVM, shared with desktop and iOS later)
  - `archive/`: `Archive` is one library. `FolderArchive` works on any `Files` (`webdav/WebDav`, `smb/Share`, `Directory`, `Subfolder`, Android's `DocumentTree`): projects are subfolders, details live in one `.document-manager/<key>.json` per document (`Register`), deleted files and earlier versions in `.trash/` for 30 days, file names `YYYY-MM-DD Sender - Title.pdf`. `Index` only takes over libraries of 0.1.0. `Contents.search` filters, counts and adds up (`Filter`, `Results`); `Handover` writes the Zip file with its overview (`Spreadsheet`, a plain `.xlsx` without a library)
  - `paperless/`: API client, custom fields (payment, contact, paid, paid on, reminder), `PaperlessArchive` with projects as nested tags
  - `scan/`: eSCL client, OCR page model with printed page numbers, `Raster` (receipt regions, page fingerprints), `Photo` (corners of a sheet that lies askew), `PlacedWord` and `Recurrence` (which words a black box covers and where else they stand)
  - `payment/`: IBAN, amounts, GiroCode (EPC069-12), BezahlCode, e-invoices (CII and UBL)
  - `sorting/`: grouping, page order, repeated photos and field drafts via Gemini Decisions (`gemini-decision-2`) plus one language model (Anthropic or OpenAI-compatible). `Letter` fills in what they leave empty from the text and the library alone, without a network; `Senders` finds who sent it, `Mentions` which earlier letters print a name (legal names behind a brand, the reader's own company), `Precedents` what that sender's documents usually are. `Knowledge` is what the letters of a library teach each other: for the scanner only what somebody saved, for old papers (`Knowledge.of`) also the names letters print themselves (`Imprints`: return addresses and shop receipts, nothing else)
- `android`: one package per screen (`home`, `project`, `document`, `review`, `edit`, `library`, `settings`; models of a screen in one library extend `library/LibraryModel`, which waits for the library, runs changes outside the screen and shows failures; lists with a selection extend `selection/SelectionModel`, which has everything that can be done with several documents) plus `archive` (`DocumentTree`, `Shelf` = an opened library with its cached contents, `Outbox` = everything waiting to be stored: every new document and every change to an existing PDF), `payment/Settlement` (every "paid" goes through WorkManager; screens read `App.contents(shelf)`, which shows waiting ones), `scan` (ML Kit scanner, mDNS printers, receipt cutting), `payment`, `contact`, `reminder`
  - `archive/Backlog`: reads the words of files the app didn't save itself, through WorkManager, and keeps them in `Shelf.texts` (`Texts` in `core`): one file per library on this phone, nothing in the library. Beside the words it keeps the start of the letter as printed, its GiroCode and its embedded invoice (`Transcript`, `<library>.letters/`), and `Readings` turns that into details. Paperless reads for itself
  - `archive/Stock`: brings every document of a drive or a server to the phone, through WorkManager over Wi-Fi, unless `Library.isKept` is off: outdated copies first, then the newest, paid bills last. Paperless waits for the charger when more than 50 are missing. A run the user starts (`loadNow`) has no constraints and hands that on to the next slice, until something fails
  - `review`: `Review` is the whole state of an unfinished review, `Reviews` the only place that keeps it on disk (`files/reviews/<id>/`: `review.json`, the scans, `pages/` with everything that can be made again)
  - `pdf`: the PDF engine (`App.pdf`); pdfbox-android edits, `PdfRenderer` rasterises, every call suspends on IO
  - `tools`: PDF tool screens; they hand back a `ToolResult` and `ToolDocuments` stores it in the library
  - `reader`: the document viewer on `androidx.pdf`'s `PdfView`; shows and changes its own `WorkingCopy` file; its settings live in `reader.json`
- `importer`: command line tool that files a folder tree into Paperless with `sorting`
- `gradle/build-logic`: `documents.jvm`, `documents.android`, `documents.detekt`

## Commands

```sh
./gradlew build                 # what CI runs: detekt, tests, lint, APKs
./gradlew :core:test            # live tests skip without their variables
./gradlew :android:installDebug
```

`./gradlew -q :core:evaluate --args="<absolute path>.jsonl"` counts right, wrong and empty fields of `Letter`. One JSON object per line: `text`, `date`, `sender`, `project`, `type`, `title`, `payment`, `deadline`, `today`; `null` means there is none, a missing key is not counted. A line with only `library` (a list of the same objects) is the library for the lines after it, otherwise all other lines are. `--titles-only` hides the library's texts, as Paperless does. `--shoebox` takes the lines as old papers nobody described (first look, second look, sender by clue; `--shoebox=half` gives every other one its title as file name), `--show` adds what is wrong or empty and every deadline, `AHEAD` or `PAST` of `--today`. Run it after every change to the rules; at most one filled field in twenty may be wrong.

Live tests:

- `PAPERLESS_TEST_URL`, `PAPERLESS_TEST_USERNAME`, `PAPERLESS_TEST_PASSWORD`: a throwaway `ghcr.io/paperless-ngx/paperless-ngx` container, written to
- `PAPERLESS_ARCHIVE_URL`, `PAPERLESS_ARCHIVE_TOKEN`: any server, read only
- `WEBDAV_TEST_URL`, `WEBDAV_TEST_USER`, `WEBDAV_TEST_PASSWORD` and `SMB_TEST_HOST`, `SMB_TEST_PORT`, `SMB_TEST_SHARE`, `SMB_TEST_USER`, `SMB_TEST_PASSWORD`: local `wsgidav` and `smbd -s <own smb.conf>`; reach them from a phone with `adb reverse`
- `GEMINI_TEST_KEY`, `PRINTER_TEST_URL` (eSCL root, `http://<host>:<port>/eSCL`)

Gradle doesn't track environment variables; add `--rerun` when only they changed.

Releases: raise `versionCode` and `versionName` in `android/build.gradle.kts` in a `release: x.y.z` commit, then push a `vx.y.z` tag. The tag builds an APK signed with the key from the `RELEASE_KEYSTORE` and `RELEASE_KEYSTORE_PASSWORD` secrets and publishes it with the tag message as notes; 1zun4/fdroid lists it within six hours. Never replace the key: installed apps only update from APKs signed with it.

## Gotchas

- Paperless: `Dialect` asks for API version 10 and falls back to 9 (2.19 and 2.20; older servers have no nested tags). PATCH `custom_fields` replaces the whole list and every entry needs a `value`, `null` too; build it with `Paperless.fields`.
- Paperless takes files in the background: a reply only means "queued". `Journal` keeps the task of every upload and changed file on the phone until it is done, then the outcome under its key; nothing on the server is deleted before that. After a day without an outcome the file counts as lost. `save` and `replace` ask once: `StillWorkingException` means "ask again with the same key", `ServiceException.refusal` means trying again is useless. "database is locked" is a failed task that is worth another try. `Journal` also keeps the listed documents: a field added to `Paperless.documents` stays empty on them until they change on the server, so drop the old list then.
- Paperless 3 stores a changed PDF as a new version (`update_version`): the id stays, the task names the version's id, not the document's. On 2.x `takeOver` copies everything to a new document and trashes the old one, so the id changes; the archive number is unique even in the trash and moves last.
- Paperless answers carry `X-Version`; a 403 or 404 without it comes from a proxy. Bulk edits touch `modified` only since 3.6, so older servers are listed in full on every load.
- Tag, sender and type names are unique per owner in Paperless, also below different parents.
- `Letter` reads `Page.layout` (`scan/PlacedLine`, columns put back into rows, cells three spaces apart), never `Page.text`: ML Kit returns blocks, so labels and values end up far apart. Its patterns match `plain(text)`: lowercase, without accents, `ß` as `ss`.
- eSCL: the scan job `Location` can name `https://`; only its path is used, on the advertised plain-HTTP port.
- `androidx.pdf` renders in an isolated process that runs `App.onCreate` too; process-wide work there checks `Process.isIsolated()` (on Android 9 that process has the app's own name).
- `androidx.pdf` 1.0.0-beta01: its service fails calls that overlap while a page is open, and `PdfView` swallows that and leaves the page blank or square (`SequentialDocument` lets one call through at a time); it counts a finished drag as still going on, so a document set after one stays blank until the next touch (`endGesture` before `pdfDocument`); it draws no underline annotations (the reader draws them) and needs Android 11 plus a current system PDF module for forms. `PdfRenderer` draws no annotations at all; the engine flattens them into a copy before rasterising.
- Replace a PDF only with `Shelf.rewrite(document, basis)`, where `basis` is the file the change was made on. `Outbox` keeps the new file on disk at once and delivers it after 2 s of quiet (uploads stay rare); `Shelf.read`, `copy` and `local` hand out the waiting file until then. If the stored file has another size by then, both versions stay (`DocumentChangedException`).
- Undo (`Outbox.before`, `undo`): the phone keeps the basis of the last change until its message was seen, at most a day, because folders keep only a day's first version. While the change waits, undo drops it; after that the basis goes back through the outbox and `Archive.revert`. A folder keeps every version that was put away in the trash (`<key>-a0-<date>`, `-a1-`), never in place of another one, and drops the copy that is current again. Paperless 3 deletes its newest version, 2.x refuses a file that is in its trash, so the old document is restored and takes over. Entries in form fields offer no undo, they would do so after every field.
- "Fill in and sign": positions in `Entry` are points of the page as shown (turned, cropped), y down; `stamp` turns them into the page's own space. Text is a subset of LiberationSans. Scripts it lacks and right-to-left text are outlines of the phone's fonts with the text as `ActualText`; `Letters.writable` drops what has no outline, such as emoji. `Raster.blank` finds the line under a finger; a rule with sides going down is the top of a box and never written on.
- `Document.earlierOf` names the document an earlier version belongs to. Paperless 3 versions have the id `<document>/<version>`: `read` takes it, everything that writes doesn't.
- `Outbox` never drops an entry on its own. `Hold` says why it waits: `CONNECTION` is tried again by WorkManager and whenever the app comes to the front, `SERVER` is asked every 3 s while the app is open (`watch`), `LOGIN` once the library loads again or the user signs in, `REFUSED` only when the user says so. Entries whose library is gone stay and can be moved. The PDF is written before the entry and deleted before it, so a PDF without an entry is a document nobody recorded yet, and `recover` brings it back unless a review still has it.
- A `Mark` (`Settlement`, `Finish`) is a change without a file, so it waits in WorkManager alone. What has to reach a library takes its constraints from `reaching`: `NetworkType.CONNECTED` only counts networks whose internet Android could check, and a server at home answers without it.
- A document is in a review or in the outbox, never in both. Put it into the outbox first (`Pending.key` is `Item.key`, `Pending.items` names the items of "Add pages"), then take it out of the review. If the app dies in between, `Reviews` drops what the outbox has when it loads, and `Outbox.deliver` waits for that.
- An archive hands out what it already has under a key and ignores the PDF. So a document that went back to its review keeps its key only while its pages are the same.
- The scanner of ML Kit leaves its pictures in `cacheDir`; `Reviews.start` moves them in one step. When the phone is full it loses the whole scan before the app sees it, so `ScanSource` checks for room first.
- `App.tidy` empties what was in `cacheDir` at process start as soon as the user opens the app anew; other apps only get files from `cacheDir/shared`. Copies of documents live in `files/recent/<library>` (opened or filed on this phone, the last 200 MB) and `files/kept/<library>` (brought by `Stock`, or opened longer ago), 1 GB for all libraries together (`Copies` in `core`, which has the list in memory: nothing else may touch the two folders). A file's name holds the document's id and `Document.stamp`, so a copy counts exactly until the file changes: the checksum on Paperless 3, otherwise size and time. On Paperless 2.x the time moves with every edit.
- When the copies don't fit, the oldest in `kept` goes first, by the time in the file system: the moment it was opened, otherwise `Document.rank` as seconds in 1970 (the document's date, paid bills behind everything else). `Contents.due` sorts by the same rank. Three rules keep `Stock` from loading and dropping the same documents in turns: a copy only goes when the rest still fills the limit, a missing document only comes when it is newer than one that would go for it, and older ones only come while 1.5 GB are free, although nothing goes above 1 GB.
- `Shelf.fetch` loads a file for `Stock` and `Backlog`: it takes the copy if there is one and keeps what it loads, so nothing is loaded twice.
- `Shelf.open` is for looking at a document: it remembers the file and falls back to an older version when the library is out of reach (`false`). `Shelf.copy` and `read` are for everything else and never hand out an older version.
- A library keeps its `Shelf` for the whole process, also when its address or login changes: `shelf.library` and `shelf.archive` are read when needed, never kept. `App.relocate` waits for running edits before it switches, so nothing reaches the old place afterwards. A place without any of the known documents becomes a library of its own (`App.replace`): every Paperless server numbers its documents from 1, so one id for two servers would mix them.
- The id of a document can change with its file (Paperless 2.x). `Shelf.find(id)` follows it, also after a restart (`Journal`); `Shelf.document(id)` in this process only (`renewed`).
- A document counts in the year of `Document.countsOn`: the day of payment, otherwise its date. Without details, the date is the one in the file name (`Details.date`), otherwise the day the file was written. A payment with nothing but an amount is a receipt (`Payment.isReceipt`): it counts as paid and is never "to pay".
- A document with bare details (`Details.isBare`: no more than a contact, a reminder and the time it was added) shows what its letter says. `Notes.over` lays that over the list: `Shelf.contents` has it, `Shelf.filed` has only what is stored, and only that goes to an archive or teaches the scanner. The first change by a person stores everything shown (`Document.edited`); from then on the letter is silent, also about fields left empty.
- `Readings` belong to the installed build: after an update every letter is read again from `<library>.letters/`, without fetching a file. The first look takes each letter for itself, the second one also names that two letters share; up to 300 papers get a second look after every change, more once a tenth is new.
- Payments of old papers come from data only: an embedded invoice (`Invoice.payment` is null for direct debit, cards and other agreed ways) or a GiroCode with an amount, unless the letter says the money is collected or paid. An amount read from the text is `Document.proposed`: it fills the form of "Edit details" and counts nowhere.
- `Document.isPaid` is null while nobody knows (`assumed` in the details file, stored as paid for older versions). The start page asks once about bills due in the last 60 days (`Contents.doubtful`, `Notes.isAsked`); after that a bill counts as open until 14 days after its day.
- A deadline that comes too late is worse than none: `Deadlines` takes no day after "frühestens" or "ab", no end of a contract with a notice period and no end of a state ("gilt bis", "arbeitsunfähig bis").
- `Archive.search` only adds what the server finds in texts the phone doesn't have (Paperless); everything else is searched in the cached list, so it works offline.
- `Archive.current` looks up one document; the document screen calls it on every resume to notice changes from elsewhere. Archives without it only notice them on refresh.
- `Shelf.look` is the quiet look when the app comes to the front, at most once a minute for a server; `refresh` shows the spinner. Wait for `isLoading`, `isRefreshing` only says whether to show it.
- App lock: before the first unlock nothing of the app is composed, and when it locks again `Lockable` hides every window that is open. Whatever opens by itself (a file from another app, a notification, the scanner) waits in `Requests` while `isClosed`; a dialog that appears on its own would lie above the lock, so it asks `LocalIsClosed` first.
- Black out (`Pdf.blackOut`) makes a new PDF from pictures of every page, also of those without a box, and never copies an object of the old file: pages share fonts, and a font keeps the letters of a blacked-out page in the order they were first used. `BlackoutTest.everywhere` hides a marker in every place a PDF can carry text, `leaks` has to find them all in the source and none in the copy; add new places there. The copy has no password, and `Secrets` keeps what can't be read in it out of its title and details.
- pdfbox-android knows only Gray and RGB; Make smaller and Black and white skip ICC, indexed and CMYK pictures.
- Folder libraries: `Document.id` is the key of the details file and survives renames and moves; a file nobody edited has a key derived from its path. Use `Document.path` for the file.
- `Texts` appends, and rewrites its file once half of it is outdated: a line is a document's distinct words, tab-separated, then a JSON note. The last line of a document counts; one without words only changes its state. Numbers stay together as printed. Reading everything again means downloading a whole NAS, so a new format has to understand the old file.
- `Backlog` notes a try before it opens a file, so a PDF that kills the process is given up after three. When the connection or the text recognition fails, nothing is marked as read and WorkManager comes back later. Scans are read and kept in portions of a minute, because a page takes a second with the app open and four without. New files are read at once for six minutes, the rest only while charging, and libraries elsewhere only on unmetered networks.
- `Share` lets one call through at a time: a long download in the background needs a connection of its own (`App.archive(library)`; close its `files`), or opening a document waits for it.
- Every change in `FolderArchive` writes the details file first, with the new `path` and the old one in `from`, then moves the file (`place`), so a stop in between loses nothing; `linked` matches files and details again on load. `StoppedTest` stops at every write; extend it with every new change.
- An empty folder isn't an empty library: a NAS without its data disk still answers. `Archive.load(known)` and `check(known)` throw `DocumentsMissingException` when none of the known documents is there. Whatever files something new calls `Shelf.check` first.
- `Files.write` goes through a hidden part file with a random name and `Files.move` never overwrites. Never write into the folder another way. Phone storage can't replace in one step: `DocumentTree` moves the old file aside as `.<name>.dm-replaced`, and `list` puts it back. Android 9 renames a file and then throws `FileNotFoundException` all the same.
- The save dialog hands back an empty new file or an old one the user agreed to replace; `document/Sharing.save` removes the old one only after writing into it. Some clouds refuse mode `wt`; only an empty file may be opened with `w` instead, which doesn't truncate. Close with `closeWithError` when stopped, otherwise Nextcloud uploads half a file.
- ML Kit reports usage to Google through `datatransport`. The manifest removes `TransportBackendDiscovery`, so there is nothing to send with; check the merged manifest after an ML Kit update.
- R8 full mode strips ML Kit's `ComponentRegistrar` constructors, smbj's `@Handler` event methods and classes that are only the answer of a `suspend` Retrofit call (the call then throws, in release builds only); keep the rules in `android/proguard-rules.pro`.
- pdfbox-android brings `bcprov-jdk15to18`, smbj `bcprov-jdk18on`; the first is excluded in `android/build.gradle.kts`.
- WebDAV: Apache answers a folder URL without trailing slash with 301, and OkHttp turns the redirected MOVE/DELETE into a GET; `WebDav` looks the type up first.
- Receipt cutting (`Raster.regions`): papers on a dark table stay apart, but two parts with a printed band between them are one sheet: the gap looks unlike the table beside it (`Sheets`). Ink groups under 5% of the page join their nearest group, so a QR code stays with its letter. Shared PDFs are never cut, so e-invoices keep their original file.
- Straightening (`Photo.sheets`): a sheet is four edges that end at each other's corners, with no print and no other sheet outside of them. An edge that runs on past its corner means a dark letterhead would be cut off, print outside means the sheet is only a box on a form or a screenshot, a straight step up in brightness means a second sheet (glare fades out and doesn't count); all three are refused, and so is paper less than 24 levels brighter than the table. When in doubt the photo stays as it is. Its numbers are pixels of a picture 1000 long. Only photos are straightened, never PDF pages or pages from the camera scanner.
- `targetSdk = 37` needs `ACCESS_LOCAL_NETWORK` for LAN servers and scanners; raise both together.
- The camera scanner needs Google Play services (an emulator image with the Play Store has them); text recognition and barcodes are built in and must keep working without. For the scanner, start the emulator with `-camera-back imagefile:<png>` and swap that file to scan another page.
- Debug builds are `net.ccbluex.documentmanager.debug` and install next to the released app. Shortcut targets take no placeholders, so `src/debug/res/xml/shortcuts.xml` repeats the launcher shortcut; change both.
- Instrumented tests (`android/src/androidTest`) run with `ANDROID_SERIAL=<emulator> ./gradlew :android:connectedDebugAndroidTest`. `DocumentTreeTest` skips unless the debug app has the phone folder `Documents/Contract` as a library.

## Code Rules

- Put code where its maintainer would look for it; no feature-glued role names (`DocumentManagerClient`, `ScanDispatcher`) and no noun soup.
- Merge parallel variants behind one interface or sealed interface; put generic helpers beside the type they extend; avoid `private const val` blocks for one-off untuned literals.
- Never use the word `resolve` in identifiers or doc comments; name lookups after what they return.
- Import every symbol at the top of the file; never write inline fully qualified class or function paths in code.
- Explicit API mode on core modules: only entry types are `public`, everything else `internal`.
- Public API shape: `suspend` actions, `StateFlow` state, sealed interfaces for alternatives, value classes for IDs and units, typed exceptions. No `!!`, `lateinit`, or `kotlin.Result`.
- Store credentials and API keys with Jetpack DataStore + Google Tink + Android Keystore (never deprecated `EncryptedSharedPreferences`), excluded from Android Auto Backup.
- Use Gradle version catalogs and convention plugins in `gradle/build-logic`; keep `config/detekt/detekt.yml` passing with zero new suppressions.
- Tests use JUnit with `kotlin.test` and no mocking libraries; fake Paperless, WebDAV, eSCL, and AI endpoints with the JDK `HttpServer`. New `Files` implementations pass `archive/FilesContract`.
- Comments explain only why or non-obvious constraints: one line, two at most. No decorative banners, step-by-step workflow narration, obvious restatements, vague TODOs, or emoji.

## UI and Copy Rules

- Native Android Material 3 components (Jetpack Compose), Compact List home layout grouped by user-editable tags.
- **One fact per screen:** never repeat the same title, sender/contact, amount, due status, folder path, or tag across a top bar, chip bar, card header, and detail rows on one screen.
- Plain user language everywhere; use protocol names (`WebDAV`, `SMB`, `PDF`, `GiroCode`, `IBAN`) only where the user needs them, never internal jargon (`OCR`, `LLM`, `JSON`, `confidence score`) or exception text.
- Every text exists in English (`values/`) and German (`values-de/`: short, „du“, quotes like „these“); lint refuses a missing one. Android's language list for the app is generated from these folders.
- Every automatic AI action (project pick, rename, page reorder, multi-receipt split, contact match) must be visible and reversible with one tap.
- Never author custom SVG icons or logos; use Material Symbols / Material Icons.
- Quiet paper-tinted neutral surfaces, 4dp grid, tabular figures for amounts/dates/IBANs; no purple gradients, glows, emoji labels, or decorative looping motion.

## Device Testing

- Test Android builds through T3 Device hub (`device_list`, `device_open`, `device_screenshot`, `agent-device`) or USB ADB devices.
- Test on a Samsung Galaxy and the Xiaomi 13T Pro.
- Never commit personal/business test documents, NAS hostnames, IP addresses, or credentials.

## Commits, PRs, and CI

- Conventional commits: `type(scope): subject`, lowercase, no trailing period (`feat`, `fix`, `refactor`, `chore`, `docs`).
- Public repo hygiene: never mention private repositories, internal tools, or personal hostnames in code, commits, PR bodies, or screenshots.
- Keep PR descriptions short and skimmable: one or two lines on what changed and why, at most 5 notable items, light and dark screenshots hosted on `1zun4/pr-assets`, and one final `Agent: <tool> (<model>)` line. Never force-push a branch with an open PR.
- GitHub Actions: `runs-on: ubuntu-latest`, Node 24 actions, `timeout-minutes` on every job, `concurrency` cancelling PR runs only.

## AI Provenance (`agent-usage`)

Every class, interface, enum, object, or top-level function written by an AI model carries `@agent <model>` as the last tag of its KDoc comment (no provider prefix, e.g. `@agent gemini-4-neon`, `@agent claude-opus-5-5`).

- A model that later changes a function's logic adds its own tag, oldest first. Renames, imports, formatting, and moves add none.
- Every commit made with an AI model adds one JSON file in `.agent-usage/` (`<yyyy-mm-dd>-<8 hex>.json`). Never edit or delete an existing usage file.
- Verify before pushing using `agent-usage` v1.2.0:

```sh
curl -fsSLo /tmp/agent-usage https://raw.githubusercontent.com/1zun4/agent-usage/v1.2.0/agent-usage
echo "4dd8f5dbac6dc84c3552d038f9311061e4216a77e79c843cf68511aa76be7011  /tmp/agent-usage" | sha256sum -c -
python3 /tmp/agent-usage check --base origin/main
```
