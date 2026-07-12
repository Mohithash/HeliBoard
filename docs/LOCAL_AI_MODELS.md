# Local AI model policy

HeliBoard+ does not bundle a generative model in this phase. Calling deterministic text utilities
"AI grammar" would be misleading, while bundling an arbitrary model would materially increase APK
size and may violate a model's redistribution, attribution, or acceptable-use terms.

## Available without a model

- Unicode-script language hints (not semantic language classification)
- Cyrillic and Greek to Latin transliteration, plus accent removal for Latin text
- Sentence-to-bullets and sentence-to-checklist conversion
- Email, URL, numeric date, and phone extraction
- Leading-sentence extractive summaries

These functions are deterministic, offline, and never open a network connection. Grammar correction,
free-form rewriting, high-quality summarization, and translation remain unavailable in Local mode until
a compatible inference runtime and model are installed.

## Model manifests

The registry accepts schema-v1 metadata for user-selected or future downloadable models. A manifest must
identify its runtime (`onnx`, `tflite`, or `mediapipe-llm`), capabilities, exact byte size, SHA-256 digest,
license name, HTTPS license URL, and optionally an HTTPS download URL. Importing a manifest does not
download or execute code and does not imply the model is compatible.

Before enabling a model, future runtime work must also:

1. show the license and download size before transfer;
2. verify SHA-256 before moving bytes into app-private storage;
3. validate tensor/tokenizer/runtime compatibility;
4. keep inference offline and bounded for memory, threads, and generation length;
5. clearly separate model attribution from HeliBoard+'s GPL-3.0-only application license;
6. support removal of all model files from settings.

No model license should be inferred from a repository name or file extension. Only metadata reviewed
against the model publisher's current license may be distributed in an official manifest catalog.

## Cloud and LAN fallback

Cloud fallback is disabled by default and is never implied by choosing the Private profile. It requires
a separate explicit preference. Every network provider, including Ollama, requires transmission consent.
Ollama may use HTTP only after a second opt-in and only for loopback, link-local, `.local`, or
private-network addresses. HTTPS remains required for every cloud endpoint.
Connection tests use model-list endpoints and upload no editor or synthetic prompt content.
