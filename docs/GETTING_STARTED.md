# Getting started with HeliBoard+

HeliBoard+ works as a normal keyboard before you enable AI, root access, or background clipboard capture.
Start with the smallest feature set you need and add network/root features later.

## 1. Enable the keyboard

Open HeliBoard+, follow Android's prompts to enable it, then select **HeliBoard+** as the current input
method. Android displays a standard warning for every third-party keyboard because a keyboard can read
what is typed. HeliBoard+ blocks its added AI and learning paths in password and other sensitive fields,
but you should still install only an APK you trust and whose checksum/signature you verified.

## 2. Try a local text shortcut

Open **HeliBoard+ Settings → Start guide** and create the sample `;email` shortcut, or open
**Clipboard & text shortcuts** to create your own snippet. The sample address is only a placeholder;
edit it before relying on it. Snippet expansion is local and does not need AI, an account, or root.

## 3. Choose how AI should work

Open **AI assistant → Choose AI provider**.

- **Local** is the safest starting point. It performs only deterministic transliteration, list/checklist,
  extraction, and basic extractive-summary operations. It does not correct grammar or translate offline.
- **OpenAI, Gemini, or DeepSeek** require a key from your own account. The provider may charge for requests
  and may retain content under its policy. HeliBoard+ cannot control that provider-side behavior.
- **OpenAI-compatible** is for a service whose API follows the supported chat-completions/model-list format.
- **Ollama / LAN** is for an endpoint you operate. Plain HTTP is allowed only for explicitly opted-in private
  network addresses; it is not equivalent to end-to-end encryption.

The connection test requests a model list and does not upload editor text. Save the provider only after
checking its model and endpoint. Keep **confirm exact text before sending** enabled until you fully understand
the workflow. API keys are encrypted with Android Keystore and excluded from configuration exports.

## 4. Use an AI command safely

With a capable provider selected, type a sentence followed by `@@`. HeliBoard+ shows the exact text to be
sent, then a result preview. The original editor text is not replaced until you accept. Retry, cancellation,
and one guarded undo are available; if the editor changed while a request was running, the result is refused.

Local mode will honestly reject commands it cannot perform. The current runtime uses dialogs: inline streaming,
diff highlighting, reply chips, and follow-up buttons are roadmap items.

## 5. Manage clipboard data

Open **Clipboard & text shortcuts → Manage clips & shortcuts** to search and organize clips/snippets with
categories, tags, colors, favorites, folders, archive, and trash. Retention limits can be changed; `0` means
no application-imposed count/byte/age limit, not infinite device storage.

JSON export is a deliberate plaintext operation. Anyone or any app that can read the exported document can
read its included clip/snippet text. API keys and AI history are not included. The suggested filename is
`heliboard-plus-clipboard.json`; the stable schema URL remains unchanged for import compatibility.

## 6. Optional root clipboard capture

Root capture is off by default and is not required for the manager or text shortcuts. Enable it only if the
device is rooted, after reading the warning, and expect it to be unsupported on some ROMs. A persistent
notification must remain visible while capture is active. HeliBoard+ does not fall back to an accessibility
service, overlay, or arbitrary AI-generated shell commands.

## What is not shipped yet

HeliBoard+ currently has no bundled generative model, offline grammar/translation model, inline AI result panel,
streaming response UI, reply suggestion chips, automatic provider fallback, cost calculator, or universal root
clipboard implementation. See [`FEATURE_GAPS.md`](FEATURE_GAPS.md) for the maintained roadmap and
[`AI_DEVICE_TEST_MATRIX.md`](AI_DEVICE_TEST_MATRIX.md) for release validation.
