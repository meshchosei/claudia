# CLAUDiA v0.1

```text
   ({[cCC©🄯c]}) |lL1|  L/a^∆^a\       |uU|   |Uu|  |dDÐÞ)    (¡i!)        L/a^∆^a\
  ({[cC     Cc]}|lL1| L/aA^ ^Aa\      |uU|   |Uu|  |dD  ÐÞ)   (:)        L/aA^ ^Aa\
 ({[cC          |lL1|L/aA^   ^Aa\     |uU|   |Uu|  |dD   ÐÞ)            L/aA^   ^Aa\
 ({[cC          |lL1|/aA^     ^Aa\    |uU|   |Uu|  |dD   ÐÞ) |i!¡|     L/aA^     ^Aa\
 ({[cC          |lL1|aA^=======^Aa\   |uU|   |Uu|  |dD   ÐÞ) |i!¡|    L/aA^=======^Aa\
 ({[cC©🄯©       |lL1|L_L=-|   @@@Aa\  |uU|   |Uu|  |dD@@ÐÞ)  |i!¡|   L/aA@@@     @@@Aa\
  ({[c©🄯©©Cc]}  |lL1⌊L_L=-|    @@AaL\ \uUµ___µUu/  |dD@ÐÞ)   |i!¡|  L/aA@@@@    @@@@AaL\
   ({[©🄯©🄯©c]}) |lL1⌊L_L=-|     @@AaL\ (uUµ_µUu)   |dDÐÞ)    |i!¡| L/aA@@@@@    @@@@@AaL\
```

Persönlicher KI-Coding- & System-Agent für den Linux-Desktop (Kotlin + Compose for Desktop, Bauhaus-Design) mit
**bidirektionalem MCP**: CLAUDiA ruft MCP-Server auf (z. B. meshchōsei) und ist selbst ein MCP-Server für Claude Code.

## Installation
```bash
su -
dpkg -i claudia_0.1_amd64.deb      # installiert nach /opt/claudia/
exit
```
Start über das Startmenü (**Entwicklung → CLAUDiA**) oder im Terminal mit `claudia` (Symlinks `/usr/local/bin/claudia` und `/usr/bin/claudia`).
Im Terminal in einem Projektordner gestartet, wird dieser zum Arbeitsordner. Deinstallation als root: `dpkg -r claudia`.
Prüfen: `/opt/claudia/bin/claudia --selftest`.
`claudia --help` zeigt Banner und Optionen, `claudia --version` Banner und Version. Beim ersten Start (je Version) erscheint ein
kurzer Start-Hinweis mit dem Banner; er steht bei jedem Start auch im Terminal.

## Modelle – automatisch erkannt
1. **Lokal:** Ollama (`127.0.0.1:11434`) und LM Studio (`127.0.0.1:1234`). Lokale Coder-Modelle werden bevorzugt vorgewählt.
2. **OpenRouter:** Key aus `OPENROUTER_API_KEY`, `~/.bashrc`/`~/.profile`/`~/.zshrc`, einem `sk-or-v1-…`-Token in `ANTHROPIC_AUTH_TOKEN` (z. B. Alias für Claude Code über OpenRouter) oder `~/.config/claudia/config.properties`
   (alternativ in der Karte „Modell-Erkennung“ eintragen). Angeboten werden alle kostenlosen (`:free`) Modelle und wenige Standard-Modelle.

Umschalten über die Modell-Leiste oben; die Wahl wird gemerkt.

## Werkzeuge des Agenten
`list_dir`, `read_file`, `search_files`, `write_file`, `edit_file`, `git_status`, `git_diff`, `git_log`, `run_shell`,
`mcp_list_tools`, `mcp_call`, `mcp_watch`, `analyze`, `job_status`, `job_cancel`.

- **`mcp_watch`** beobachtet ein lesendes MCP-Werkzeug über Zeit (z. B. meshchosei → `get_logs`, 15 Min alle 30 s) als
  Hintergrundjob in CLAUDiA, speichert nur neue Einträge als JSONL und meldet sich am Ende automatisch – der Agent wertet dann aus.
- **`analyze`** führt ein Python-Snippet zur Auswertung aus, abgeschottet per bubblewrap: kein Netz, Home/`/run`/`/tmp`
  ausgeblendet, Arbeitsordner nur lesend, beschreibbar nur der Scratch-Ordner. Ohne `bwrap` nur nach Bestätigung.
- **Scratch-Ordner** `~/.cache/claudia/scratch` für Hilfsdateien und Zwischenergebnisse – lesen/schreiben ohne Rückfrage.
- **„Für diese Aufgabe erlauben“** im Freigabe-Dialog: gleichartige Aktionen (dieselben Befehle, dasselbe MCP-Werkzeug,
  derselbe Ordner) laufen bis zum nächsten Prompt ohne weitere Rückfrage. Nie für kritische Aktionen, `sudo`, Shells,
  `rm`, `curl`, Umleitungen in Dateien oder `$(…)`.

| Aktion | Freigabe |
|---|---|
| Lesen im Arbeitsordner, Git lesen, lesende Shell-Befehle (`ls`, `cat`, `grep`, `git status` …) | direkt |
| `mcp_watch` auf lesende Werkzeuge, `analyze` in der Sandbox, Dateien im Scratch-Ordner | direkt |
| Lesen außerhalb des Arbeitsordners | Bestätigung |
| Sensible Pfade (`~/.ssh`, `.env`, Keystores, Token-Dateien) | Bestätigung (rot markiert) |
| Dateien schreiben/ändern, alle anderen Shell-Befehle, nicht-lesende MCP-Werkzeuge | Bestätigung mit Vorschau |
| `rm -rf /`, `mkfs`, `dd of=/dev/…`, `curl … \| sh`, `shutdown` … | gesperrt |

## Claude Code ↔ CLAUDiA
CLAUDiA startet einen MCP-Server auf `http://127.0.0.1:47920/mcp` (nur lokal, Bearer-Token, fremde Origins abgewiesen).
In der Karte „Claude Code ↔ CLAUDiA“ kopiert ein Klick den fertigen Befehl:
```bash
claude mcp add --transport http claudia http://127.0.0.1:47920/mcp --header "Authorization: Bearer <token>"
```
Werkzeuge für Claude Code: `get_claudia_status`, `get_claudia_history` (Geheimnisse geschwärzt), `post_claudia_review`
(erscheint in der Karte „Hinweise von Claude Code“ und lässt sich per Klick an CLAUDiA übergeben).

## Externe MCP-Server
Bekannte lokale Server (meshchōsei auf `127.0.0.1:47913`) werden automatisch geprüft. Weitere in
`~/.config/claudia/config.properties`: `mcp.<name>.url=…` und `mcp.<name>.token=…`.

## Bauen
```bash
./gradlew test          # Unit-Tests
./gradlew run           # starten
./gradlew packageDeb    # build/compose/binaries/main/deb/claudia_0.1_amd64.deb
```
