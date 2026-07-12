# HeliBoard+ feature-gap roadmap

This document separates current user-facing behavior from code foundations and proposed work. A class,
data model, reducer, or unit test is not treated as a shipped feature until a user can reach and complete
the workflow in the app or keyboard.

## Highest-priority release gaps

1. Complete physical-device tests for `@@`, selected text, preview/accept/retry, cancellation, guarded undo,
   configuration import/export, root capture, snippets, and all supported network-provider protocols.
2. Expand the initial feature guide into task-oriented setup for privacy controls, clipboard management, snippets,
   and root capture. Keep provider testing content-free and never enable cloud or root behavior automatically.
3. Replace developer-oriented errors and raw identifiers with actionable explanations, while keeping detailed
   diagnostics free of keys, prompts, clipboard text, and provider payloads.
4. Establish a reproducible signed-release process, upgrade test, rollback plan, and published checksums.
5. Finish localization of HeliBoard+-specific UI. The legacy HeliBoard translation catalog remains intact;
   new HeliBoard+ product identity strings currently fall back to English by design.

## AI runtime gaps

- The inline panel state model is not rendered. Runtime requests still use attached dialogs.
- Streaming responses, a Stop control for streamed generation, visual diffs, reply chips, and
  Shorter/Longer/Regenerate follow-ups are not shipped.
- Command-pin normalization exists, but pin management and pinned keyboard toolbar actions do not.
- Fast/Cheap/Private/Best profiles and fallback policy data exist, but the live coordinator invokes only the
  selected provider. Automatic fallback, per-profile model selection, and cost-aware routing remain future work.
- Model manifests can be validated and stored, but there is no model catalog, downloader, verified installation,
  tokenizer/inference runtime, or bundled generative model.
- Local mode therefore does not provide generative grammar correction, rewriting, conversational replies, or
  offline translation. It provides only the deterministic tools listed in `LOCAL_AI_MODELS.md`.
- Token/cost estimates cannot be authoritative without current provider pricing and tokenizer support. The app
  should never present guessed cost as a billable quote.

## Clipboard and text-expander gaps

- Root background capture depends on ROM-specific shell behavior and needs a tested compatibility list.
- JSON transfer is supported, but dedicated Texpand/Typing Hero importers are not shipped.
- Form fields, contact variables, calculator expressions, interactive variable prompts, and clipboard-stack
  operations are not shipped.
- Keyboard-side browsing/suggestion chips for snippets and direct insertion from the standalone manager need
  a consistent navigation and editor hand-off design.
- Large-history performance, low-storage handling, Keystore invalidation recovery, and accessibility need device tests.

## Privacy and operations gaps

- High-risk app detection is heuristic. Users still need clear allowlist/denylist guidance, and work-profile behavior
  must be verified on managed devices.
- Provider connection tests use model-list endpoints without editor text, but some providers may still count or log
  those requests under their own policies.
- No cloud request should be described as anonymous or zero-retention; retention and billing are controlled by the
  chosen provider and account.
- Root capture, exported plaintext JSON, private-LAN endpoints, and cloud fallback require especially clear warnings.
- Security review, dependency review, accessibility audit, battery testing, and crash/ANR monitoring are required
  before calling the fork stable.

## Compatibility that must not be casually renamed

HeliBoard+ intentionally keeps the existing application ID, Kotlin/Java package and namespace, authorities,
preference keys, database filenames, Keystore aliases, backup internals, and published JSON schema URLs. Renaming
those values would risk breaking upgrades, user data, Android component discovery, or imported files. Visible
product names and suggested export/APK filenames may use HeliBoard+ without changing these compatibility contracts.
