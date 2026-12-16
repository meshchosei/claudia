# Privacy

CLAUDiA is a desktop application that runs on your own computer. There is **no CLAUDiA server**, no account and
**no telemetry**: CLAUDiA does not send usage, crash or analytics data to the developer (`meshchosei`) or to anyone else.

## AI models: server locations and data processing

With a cloud model, your input leaves your computer and goes to external servers – together with everything CLAUDiA
sends along for the task. If **AI auto-reply** is on for a channel (e.g. Matrix), this also applies to incoming messages.

Where those servers are depends on the provider and the routing – mostly in the **USA**, in **China** or in **Europe**:

- **USA:** e.g. Anthropic (Claude), OpenAI
- **China:** e.g. DeepSeek, Qwen (when run by their makers)
- **Europe:** e.g. Mistral
- **Depends on routing:** OpenRouter, FreeLLMAPI and other intermediaries pass requests on to changing providers. A
  FreeLLMAPI gateway running locally sends them to the cloud as well.

What counts is who runs the model, not who developed it.

AI processing stays **entirely on your own system** only with purely local backends such as **Ollama** or **Lemonade**
on this computer. Exception: cloud models connected through Ollama run on someone else's servers.

So with external models:

- Do not send unprotected sensitive, confidential or personal data.
- Do not pass on other people's chat messages without their consent.
- Check the privacy terms of the provider you choose.

## What is stored locally

Everything stays on your computer, in your home directory (configuration and clone keys with owner-only permissions):

| Location | Contents |
|---|---|
| `~/.config/claudia/` | settings (`config.properties`), API keys, MCP token, team secret, remote/clone entries and clone keys, global memory (`memory.md`), custom `/commands`, model catalog and reachability |
| `~/.local/share/claudia/history/` | session archive of your conversations (for `search_history`, at most 500 sessions) |
| `<workspace>/.claudia/` | project memory and project `/commands` |
| `/var/lib/claudia-headless/` | the same for the headless service (`claudia-headless`) |

You can inspect, back up or delete these folders at any time.

## Which connections CLAUDiA makes

| Connection | When | What is sent |
|---|---|---|
| **Update check** `api.github.com/repos/meshchosei/claudia/releases/latest` | once at start-up and on demand ("Check for updates now") | a plain request for the latest version (User-Agent `CLAUDiA-update-check`). Like any web request, GitHub sees your IP address. Disable: `update_url=off` in `config.properties` |
| **Local LLMs** (Ollama, LM Studio, `llama.cpp`, local OpenAI-compatible servers) | always, only `127.0.0.1` or the address you entered | prompts stay on your computer or in your network |
| **Local CLIs** (command-line tools you configured) | when you pick a CLI model | the CLI decides where it sends data – cloud CLIs send the prompt to their vendor |
| **Online AI providers** (OpenRouter, Groq, Hugging Face, Mistral, Google, NVIDIA, Cerebras, Cohere, OVHcloud, llm7 and others) | only if you **enter your own key** or enable **"Use free online sources" / the starter setup** | model lists are fetched; **prompts** go only to the currently active online model (see below) |
| **Free LLM catalog** (`raw.githubusercontent.com`: `open-free-llm-api/awesome-freellm-apis`, `mnfst/awesome-free-llm-apis`) | only with free online sources enabled | plain download of public lists |
| **Default providers** (`raw.githubusercontent.com/meshchosei/claudia/main/providers.json`) | on catalog refresh (only with free online sources enabled) and on "Reload sources from GitHub" | plain download of a public file; no keys or settings are sent. Disable: `providers_url=off` in `config.properties` |
| **Your own clones** (LAN, SSH tunnel, remote) | when you add or connect them | tasks and admin calls directly between your devices |
| **LAN announcement** (UDP broadcast, port 47930) | only in LAN mode ("Reachable in LAN") or for the headless service | instance id, host name, port, active model name and status – only within your own network |
| **`fetch_url`** | when CLAUDiA should fetch a web page and you approve it | a normal HTTP request for that page |
| **External MCP servers** | only those you add yourself | whatever that server requires |
| **Matrix channel** (your homeserver) | only if you enable it under "Message channels" or test it there | access token, fetching new messages from the configured room, test, reply and the messages you type in the “Matrix” tab. Replies may contain content from files and command output; the room is unencrypted, so the homeserver operator can read it |
| **Telegram channel** (`api.telegram.org`) | only if you enable or test it | bot token, fetching new messages sent to the bot, replies and the messages you type in the “Telegram” tab. Bot chats are not end-to-end encrypted |
| **ntfy channel** (ntfy.sh or your server) | only if you enable or test it | credentials, topic, replies and your messages; anyone who knows the topic and has access can read along |
| **Email channel** (your IMAP/SMTP provider) | only if you enable or test it | login, fetching new mail from the configured folder, sending replies |
| **MeshCore channel** (your meshchōsei) | only if you enable or test it | fetching and sending via the MCP server; messages then travel by radio and can be overheard |
| **Git monitor** (GitHub, Codeberg, GitLab or your server) | only if you enable or test it | regular read requests for the repositories you entered, plus that server's API token if you entered one. With forwarding, notifications including their text also go to the chosen channel; with AI auto-reply, to the model |

**Fresh install:** CLAUDiA starts "naked" – it only uses local LLMs and providers whose key you entered in CLAUDiA itself.
Keys from environment variables or shell files (e.g. `~/.bashrc`) and anonymous online providers are only used after you
enable the starter setup or "Use free online sources".

## What online providers see

As soon as an online model is active, its provider receives your prompts **and everything CLAUDiA sends along for the
task**: conversation history, memory facts, file contents and command output read by the tools. The provider's own terms
apply to this data – free offerings sometimes use inputs for training.

Good to know:

- If **no local model** is available but an online provider is enabled, CLAUDiA preselects an online model at start-up
  (local models always take precedence). The active model is shown in the top bar.
- If a **free** online model returns a rate limit (HTTP 429), CLAUDiA falls back to another free online model – possibly
  from a different provider – and notes this in the history. Local and paid models never fall back.
- To keep prompts inside your own network, use only local models or your own clones and leave free online sources off.

## Security notes

- The built-in MCP server listens on `127.0.0.1` by default and requires a bearer token. In LAN mode or with `--no-auth`
  (headless package default), devices in your private network can connect – see the handbook.
- Clones never return provider keys to the mother; their status only says "set".
- Keys, tokens, passwords and private keys are redacted in the history, session archive and shell output before they are
  stored or sent to a model. Shell commands that read key/token files (`~/.ssh`, `.env`, `config.properties`,
  `keys.json` …) always need your explicit approval.
- `config.properties` with your keys is created owner-only (0600) from the start.
- `fetch_url` only fetches public addresses – local, private and cloud metadata addresses (e.g. `169.254.169.254`, also
  via IPv6 detours) are blocked.

## Contact

Questions and reports: https://github.com/meshchosei/claudia (issues).
