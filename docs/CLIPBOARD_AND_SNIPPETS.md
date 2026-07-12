# Clipboard and snippets

HeliBoard+'s clipboard manager is an independently designed, local clipboard-history and text-expansion system. No Texpand or Typing Hero source code is used.

## Storage and privacy

- Captured clips and reusable snippets are distinct records in a paginated SQLite store.
- Text and alternative templates are encrypted per record with Android Keystore AES-GCM. Indexed metadata includes title, shortcut, folder, color, tags, pin/favorite/state, and timestamps.
- The database lives below `noBackupFilesDir` and is excluded from Android backup and device transfer. Export is an explicit plaintext SAF operation.
- Root monitoring and the manager use the same repository. Duplicate captures update the existing record.
- Password, incognito, no-learning, work-profile, unknown-source, high-risk-app, and sensitive-content gates still apply. Clipboard content is never sent to AI automatically.
- A one-time migration imports the previous encrypted `root_clipboard.enc` file, then renames it as migrated. A failed migration leaves the source intact.

Count and byte limits apply to history clips. `0` means no application limit; Android's available storage remains the physical limit. Age retention is independent and `0` keeps clips forever. Snippets and pinned clips are never automatically evicted.

## Text expansion

Each snippet has a unique shortcut, optional case sensitivity and word-boundary checking, and one or more templates. Expansion can run on space, tab, enter, and/or an explicit delimiter. Alternative modes are Ask, First, Random, and Sequential.

Supported template variables:

- `${cursor}` — final cursor location
- `${date}` and `${time}` — current local date/time
- `${date:+3d}`, `${date:-2w}`, `${date:+1m}`, `${date:+1y}` — date offsets
- `${snippet:shortcut}` — another snippet; cycles and nesting deeper than eight references are rejected

Automatic replacement validates the editor snapshot immediately before a batch edit. Expansion is disabled in password, incognito, no-learning, and user-blocked apps.

## JSON schema v1

The top-level fields are `schema`, `version`, `exportedAt`, `categories`, `items`, and optional `settings`. Item fields are the serializable fields in `ClipboardItem`, including `kind`, `title`, `text`, `templates`, `shortcut`, category/color/tags, and state. API keys, AI history, model data, usage counters, and source-package privacy data are never exported.

Imports are limited to 16 MiB, nesting depth 24, 1,000 categories, 20,000 items, 100 templates per item, and 100 tags per item even when storage is configured as unlimited. The manager previews counts, conflicts, and warnings before one transactional import with Skip, Replace, or Rename conflict handling.

See [`clipboard-snippets.sample.json`](clipboard-snippets.sample.json) for a multiple-shortcut import example.

## Device-test gaps

Device testing is still required for IME cursor placement in diverse editors, Ask dialogs attached to the IME window, SAF document providers, Keystore invalidation, low-storage behavior, and each ROM/root implementation.

