# Document Manager

Android-first document scanner and organizer (Jetpack Compose, Material 3, `minSdk = 28`, Jetpack `androidx.pdf:pdf-compose`) backed by a shared Kotlin core for desktop and iOS later.

## Planned Modules

Follow dependency direction strictly; generic modules never import app or product UI code.

- `core:model`: domain types (projects, sub-projects, tags, documents, pages, payment details, contact references, sync targets)
- `core:storage`: local SAF, WebDAV, SMB, hidden sync-root sidecar index, atomic file writes (`*.tmp` then rename)
- `core:document`: multi-page searchable PDF assembly/append, multi-receipt crop split, EPC069-12 (GiroCode) parser/encoder, perceptual duplicate hashing
- `core:scanner`: mDNS discovery and eSCL / AirScan network scanner client (platen and duplex ADF)
- `core:ai`: provider-agnostic sorting and field extraction (`DocumentClassifier`, `DocumentExtractor`) supporting on-device ML Kit GenAI (Decisions + Prompt via AICore), Gemini Decisions (`gemini-decision-2`), Anthropic (`claude-haiku-5-5`), and OpenAI-compatible endpoints
- `app:android`: Jetpack Compose Material 3 Compact List UI, Jetpack `androidx.pdf:pdf-compose` built-in viewer, ML Kit Document Scanner, Contacts linking, bank app handoff and quick-copy payment notification, WorkManager offline queue and folder watcher

## Code Rules

- Put code where its maintainer would look for it; no feature-glued role names (`DocumentManagerClient`, `ScanDispatcher`) and no noun soup.
- Merge parallel variants behind one interface or sealed interface; put generic helpers beside the type they extend; avoid `private const val` blocks for one-off untuned literals.
- Never use the word `resolve` in identifiers or doc comments; name lookups after what they return.
- Import every symbol at the top of the file; never write inline fully qualified class or function paths in code.
- Explicit API mode on core modules: only entry types are `public`, everything else `internal`.
- Public API shape: `suspend` actions, `StateFlow` state, sealed interfaces for alternatives, value classes for IDs and units, typed exceptions. No `!!`, `lateinit`, or `kotlin.Result`.
- Store credentials and API keys with Jetpack DataStore + Google Tink + Android Keystore (never deprecated `EncryptedSharedPreferences`), excluded from Android Auto Backup.
- Use Gradle version catalogs and convention plugins in `gradle/build-logic`; keep `config/detekt/detekt.yml` passing with zero new suppressions.
- Tests use JUnit with `kotlin.test` and no mocking libraries; fake HTTP, WebDAV, eSCL, and AI endpoints with the JDK `HttpServer`.
- Comments explain only why or non-obvious constraints: one line, two at most. No decorative banners, step-by-step workflow narration, obvious restatements, vague TODOs, or emoji.

## UI and Copy Rules

- Native Android Material 3 components (Jetpack Compose), Compact List home layout grouped by user-editable tags.
- **One fact per screen:** never repeat the same title, sender/contact, amount, due status, folder path, or tag across a top bar, chip bar, card header, and detail rows on one screen.
- Plain user language everywhere; use protocol names (`WebDAV`, `SMB`, `PDF`, `GiroCode`) only where the user needs them, never internal jargon (`OCR`, `LLM`, `JSON`, `confidence score`).
- Every automatic AI action (project pick, rename, page reorder, multi-receipt split, contact match) must be visible and reversible with one tap.
- Never author custom SVG icons or logos; use Material Symbols / Material Icons.
- Quiet paper-tinted neutral surfaces, 4dp grid, tabular figures for amounts/dates/IBANs; no purple gradients, glows, emoji labels, or decorative looping motion.

## Device Testing

- Test Android builds through T3 Device hub (`device_list`, `device_open`, `device_screenshot`, `agent-device`) or USB ADB devices.
- Verify both the on-device ML Kit GenAI / AICore path (supported Samsung Galaxy / Pixel devices) and the cloud fallback + aggressive background battery path (Xiaomi 13T Pro / HyperOS).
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
