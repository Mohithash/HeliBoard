# AI keyboard feature matrix

Audit target: [Eluea/KGPT](https://github.com/Eluea/KGPT), reviewed at commit
`0ed5928139a613b972cd0ec523953f3061d4be6e`. Its repository `LICENSE` is GNU GPL v3; HeliBoard is
also GPL-3.0-only. No KGPT source was copied: this implementation was designed against HeliBoard's
own IME APIs. KGPT is an LSPosed/Xposed
module with different process, UI, and editor assumptions, so its code is not directly reusable here.
Any future source-level reuse must retain copyright notices, source availability, and other GPLv3 obligations.

| Capability | HeliBoard status | Notes |
|---|---|---|
| BYOK providers | Implemented | OpenAI-compatible OpenAI/DeepSeek chat completions and Gemini generateContent. |
| Prompt shortcut after typed text | Implemented, initial | `@@` and enabled stored triggers run after a committed `@`; result applies only to an unchanged editor snapshot. |
| Grammar, improve, translate, summarize, explain, formal, casual | Implemented as defaults | Stored command schema supports enable/disable and custom prompt/trigger data. Settings editor UI remains deferred. |
| Password/private/incognito protection | Implemented | Password, no-learning, incognito, disabled consent, and denied packages are rejected before text extraction/network. |
| Per-app denylist | Implemented | Comma-separated Android package names in AI settings. |
| Preview/accept/retry | Deferred | Long text should use preview before this is considered complete. Current triggers target the current sentence. |
| Selected-text toolbar actions | Deferred | Requires a dedicated toolbar surface and selection lifecycle integration. |
| Progress/cancel/undo UI | Deferred | Stale results are discarded; generation cancellation exists internally, but user controls and undo chip remain. |
| Streaming/model discovery | Deferred | Direct REST intentionally keeps dependencies small. |
| Hooking or modifying other apps | Not suitable | Conflicts with HeliBoard's keyboard-native architecture and raises security/compatibility risk. |

## Security invariants

- API keys are AES-GCM encrypted with Android Keystore and excluded from backup/device transfer.
- Prompt text and keys are never logged.
- Remote AI is opt-in twice: disclosure consent and a separate enable switch.
- A response is committed only if text-before-cursor and selection still exactly match the request snapshot.
- Network failure, missing key, cancellation, or stale editor state leaves the original text untouched.
