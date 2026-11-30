## Provider APIs

APIs run by the companies that train or fine-tune the models themselves.

### [Aion Labs](https://www.aionlabs.ai/app/api-keys/) 🇮🇱

Permanent free tier. API access requires verifying a payment card, which is never charged. 15 RPM, 20K tokens/day. Specialized for roleplay and storytelling.

Base URL: `https://api.aionlabs.ai/v1`

| Model Name                       | Context | Max Output | Modality         | Rate Limit      |
| -------------------------------- | ------- | ---------- | ---------------- | --------------- |
| `aion-labs/aion-2.0`             | 128K    | 32K        | Text (reasoning) | 15 RPM, 20K TPD |
| `aion-labs/aion-rp-llama-3.1-8b` | 32K     | 32K        | Text             | 15 RPM, 20K TPD |
| `aion-labs/aion-3.0`             | 128K    | 32K        | Text (reasoning) | 15 RPM, 20K TPD |
| `aion-labs/aion-3.0-mini`        | 128K    | 32K        | Text (reasoning) | 15 RPM, 20K TPD |

### [Cohere](https://dashboard.cohere.com/api-keys) 🇨🇦

Free "Trial" API key, no credit card. 1,000 API calls/month. Non-commercial use only.

Native API base URL: `https://api.cohere.com/v2`

OpenAI-compatible base URL: `https://api.cohere.ai/compatibility/v1`

| Model Name          | Context | Max Output | Modality         | Rate Limit |
| ------------------- | ------- | ---------- | ---------------- | ---------- |
| Command A+ (218B)   | 128K    | 64K        | Text + Image     | 20 RPM     |
| Command A (111B)    | 256K    | 8K         | Text             | 20 RPM     |
| Command R+          | 128K    | 4K         | Text             | 20 RPM     |
| Command R           | 128K    | 4K         | Text             | 20 RPM     |
| Command R7B         | 128K    | 4K         | Text             | 20 RPM     |
| Command A Reasoning | 256K    | 32K        | Text (reasoning) | 20 RPM     |
| Command A Translate | 8K      | 8K         | Text             | 20 RPM     |
| Command A Vision    | 128K    | 8K         | Text + Image     | 20 RPM     |
| Command R7B Arabic  | 128K    | ~4K        | Text             | 20 RPM     |
| Aya Expanse 32B     | 128K    | 4K         | Text             | 20 RPM     |
| Aya Vision 32B      | 16K     | 4K         | Text + Image     | 20 RPM     |

## Inference providers

### [Kilo Code](https://app.kilo.ai/profile) 🇺🇸

Free models with no credit card and no API key required. `kilo-auto/free` auto-router dynamically routes to models in the free pool. [^5]

Base URL: `https://api.kilo.ai/api/gateway`

| Model Name                                           | Context | Max Output | Modality    | Rate Limit |
| ---------------------------------------------------- | ------- | ---------- | ----------- | ---------- |
| `nvidia/nemotron-3-ultra-550b-a55b:free`             | 1M      | 65K        | Text        | 200 req/hr |
| `nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free` | 256K    | 65K        | Multimodal  | 200 req/hr |
| `openrouter/free`                                    | Varies  | Varies     | Text        | 200 req/hr |
| `nvidia/nemotron-3.5-lightning:free`                 | 1M      | 65K        | Text        | 200 req/hr |
| `kilo-auto/free`                                     | 256K    | 32K        | Text        | 200 req/hr |
| `nvidia/nemotron-3.5-super-vl:free`                  | 1M      | 131K       | Multimodal  | 200 req/hr |
| `stealth/glyph-cluster`                              | 256K    | 256K       | Text (code) | 200 req/hr |

### [LLM7.io](https://token.llm7.io) 🇬🇧

API gateway whose `turbo` models answer with no key and no account. LLM7 no longer documents this free access or its limits, so it can end without notice. [^10]

Base URL: `https://api.llm7.io/v1`

| Model Name       | Context | Max Output | Modality | Rate Limit    |
| ---------------- | ------- | ---------- | -------- | ------------- |
| `gpt-oss:20b`    | 128K    | —          | Text     | Not published |
| codestral-latest | 32K     | —          | Text     | Not published |

## Glossary
