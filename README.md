# CLAUDiA v2.0.2

```text
   ({[cCC©🄯c]}) |lL1|   /a^∆^a\      |uU|   |Uu| |dDDÐÞ)   (¡i!    /a^∆^a\ 🄯
  ({[cC     Cc]}|lL1|  /aA^ ^Aa\     |uU|   |Uu| |dD   ÐÞ)  (:)   /aA^ ^Aa\
 ({[cC          |lL1| /aA^   ^Aa\    |uU|   |Uu| |dD    ÐÞ)      /aA^   ^Aa\
 ({[cC          |lL1|/aA^     ^Aa\   |uU|   |Uu| |dD    ÐÞ)|i!¡|/aA^     ^Aa\
 ({[cC          |lL1|aA^=======^Aa\  |uU|   |Uu| |dD    ÐÞ)|i!¡|aA^=======^Aa\
 ({[cC©🄯©       |lL1|L_L=-|   @@@Aa\ |uU|   |Uu| |dD   ÐÞ) |i!¡|A@@@     @@@Aa\
  ({[c©🄯©©Cc]}  |lL1⌊L_L=-|  @@@@AaL\\uUµ___µUu/ |dDD@ÐÞ)  |i!¡|A@@@@   @@@@AaL\
   ({[©🄯©🄯©c]}) |lL1⌊L_L=-| @@@@@@AaL\(uUµ_µUu)  |dDDÐÞ)   |i!¡|@@@@@@ @@@@@@AaL\
```

Persönliche KI-Coding- & System-Schwester für den Linux-Desktop (Kotlin + Compose for Desktop, Bauhaus-Design) mit
**bidirektionalem MCP**: CLAUDiA ruft MCP-Server auf (z. B. meshchōsei) und ist selbst ein MCP-Server für jedes MCP-fähige Programm.

> **Vollständige Anleitung:** [`HANDBUCH.md`](HANDBUCH.md) – alle Funktionen, Kommandozeilen-Optionen, `/slash`-Befehle,
> Werkzeuge, MCP-Werkzeuge, Tastenkürzel, Mutter-/Klon-Architektur, Modell-Kataloge, Gedächtnis und Sicherheitsregeln.
> In der App: **„?“** oben rechts oder **F1** (mit Suche und dem kompletten Handbuch).

![CLAUDiA 2.0.0: Startbildschirm mit Hintergrundmotiv, Tarantel und rotem Pfeil](docs/screenshot2.png)

![CLAUDiA 2.0.0: Chat und Code-Inspektor mit Dateibaum und Editor nebeneinander](docs/screenshot1.png)

## Installation
```bash
su -
dpkg -i claudia_2.0.2_amd64.deb     # installiert nach /opt/claudia/
exit
```
Start über das Startmenü (**Entwicklung → CLAUDiA**) oder im Terminal mit `claudia` (Symlinks `/usr/local/bin/claudia` und `/usr/bin/claudia`).

Das Paket bringt seine Java-Laufzeit selbst mit; `Depends:` nennt nur Desktop-Bibliotheken, die es ab Linux Mint 20 /
Ubuntu 20.04 / Debian 11 gibt (`libc6 (>= 2.31)`, X11, freetype, fontconfig, libgl1, xdg-utils). Damit CLAUDiA auf so alten
Systemen auch **startet**, stammt die gebündelte Laufzeit aus einem portablen JDK: `./build-release.sh` lädt dafür einmalig
Eclipse Temurin 21 (Linux x64), prüft die SHA-256-Summe und legt es unter `~/.cache/claudia-build/` ab. Ein eigenes JDK geht
vor: `claudia.jdk=/pfad/zum/jdk` in `~/.gradle/gradle.properties` (oder `CLAUDIA_JDK`). Der Release-Bau bricht ab, wenn eine
gebündelte Bibliothek eine neuere glibc als 2.31 verlangt (ein einzelner Gradle-Aufruf warnt nur). Für abgesicherte
amd64-Klone gilt dasselbe (`./build-secure-clone.sh`).
Im Terminal in einem Projektordner gestartet, wird dieser zum Arbeitsordner. Deinstallation als root: `dpkg -r claudia`.
Prüfen: `/opt/claudia/bin/claudia --selftest`.
`claudia --help` zeigt Banner und Optionen, `claudia --version` Banner und Version. Beim allerersten Start erscheint
ein ruhiges Hinweis-Fenster (Signet, `CLAUDiA v2.0.2`, Banner, Disclaimer zur Eigenverantwortung, DE/EN); erst **„Verstanden &
starten“** schließt den Start ab und wird als `disclaimer_accepted_version` gemerkt. Jederzeit wieder: **Über** →
**Disclaimer**. Der Haftungshinweis steht bei jedem Start auch im Terminal.

## Modelle – automatisch erkannt
**Modell-Liste mit Lesezeichen (ab v0.9.9):** Kurzer Klick wählt ein Modell; **langes Drücken (~0,8 s) oder Rechtsklick**
zeigt an der Zeile **★** (Favorit) und die Router-Badges **`1` Alltag · `2` Coding · `3` Eskalation**. Belegte Stufen und
Favoriten stehen ganz oben; der Umschalter `aktiv` / `aus` rechts in der Überschrift `LOKAL-ROUTER · STUFEN` (Text vor dem Status-Kästchen: grün = an, schwarz = aus) schaltet den
3-Stufen-Router mit einem Klick scharf. Details: [`HANDBUCH.md`](HANDBUCH.md) → „Lesezeichen & Lokal-Router“.

1. **Lokal:** Ollama (`127.0.0.1:11434`) und LM Studio (`127.0.0.1:1234`). Lokale Coder-Modelle werden bevorzugt vorgewählt.
   **Lokales FreeLLMAPI-Gateway** (Schalter „Lokales FreeLLMAPI erkennen“ unter „Einstellungen → Modelle & Katalog“, Standard aus,
   dauerhaft gespeichert): Ist er an, fragt CLAUDiA bei jeder Modellsuche `<URL>/models` ab – Standard `http://127.0.0.1:3001/v1`,
   im URL-Feld daneben änderbar (anderer Port oder ein Mini-Server im LAN, z. B. `192.168.178.20:3001` → wird zu
   `http://192.168.178.20:3001/v1` ergänzt; gespeichert als `freellmapi_url`). Achtung: Über das LAN geht ein gesetztes Token
   unverschlüsselt per HTTP. Gezeigt werden die
   Modelle des `freellmapi`-Routers als eigene Gruppe **LOKALES GATEWAY · FREELLMAPI** – Router-Modelle (`auto`, `auto:fast`,
   `auto:smart`, `fusion`) zuerst, dann die freigeschalteten Anbieter-Modelle. Ein optionales Token (`freellmapi-…`) lässt sich
   im kompakten Feld daneben eintragen (`config.properties`, 0600) und geht nur an diese Gateway-Adresse. Ist der Schalter aus,
   wird das Gateway gar nicht angesprochen.
2. **OpenRouter:** Key aus `OPENROUTER_API_KEY`, `~/.bashrc`/`~/.profile`/`~/.zshrc`, einem `sk-or-v1-…`-Token in `ANTHROPIC_AUTH_TOKEN` (z. B. Alias für Claude Code über OpenRouter) oder `~/.config/claudia/config.properties`
   (alternativ unter „Einstellungen → Modelle & Katalog“ eintragen). Angeboten werden alle kostenlosen (`:free`) Modelle und wenige Standard-Modelle.
3. **Anonym, ohne Anmeldung und ohne Key:** OVHcloud AI Endpoints (`oai.endpoints.kepler.ai.cloud.ovh.net`, z. B. `Qwen3.8-27B`)
   und LLM7.io (`api.llm7.io`, nur die kostenlosen Stufen). Damit startet und antwortet CLAUDiA auch ganz ohne Key und ohne
   Ollama. Die anonymen Kontingente sind klein (wenige Anfragen pro Minute) – bei 429 weicht CLAUDiA automatisch aus.
4. **Anbieter als reine Daten – `providers.json`:** Im Code steht kein Online-Anbieter. Die Standard-Quellen (OpenRouter,
   Groq, Mistral, Hugging Face, Anthropic, OpenAI, die anonymen und freien Anbieter, Key-Variablen, Katalog-Quellen) liegen in
   [`providers.json`](providers.json) im Repository und eingebettet im Paket. Beim ersten Start entsteht daraus
   `~/.config/claudia/providers.json` (Rechte 0600); beim Katalog-Refresh und per **„Quellen von GitHub nachladen“** holt
   CLAUDiA die aktuelle Fassung von `raw.githubusercontent.com/meshchosei/claudia/main/providers.json` – lokale Keys,
   bearbeitete, selbst angelegte und gelöschte Quellen bleiben dabei erhalten (`providers_url=off` in `config.properties`
   schaltet das ab). Unter *Einstellungen → Modelle & Katalog* lässt sich **jede** Quelle bearbeiten und löschen.
   OpenAI und Anthropic sind als kostenpflichtig markiert und werden nie automatisch als Ausweichmodell gewählt.
5. **Free-LLM-Katalog:** Beim Start lädt CLAUDiA im Hintergrund den Katalog von
   [awesome-freellm-apis](https://github.com/open-free-llm-api/awesome-freellm-apis) (`status.json`, Fallback `README.md`)
   und legt ihn als bearbeitbare Kopie in `~/.config/claudia/providers.json` ab (`"enabled": false` deaktiviert einen
   Anbieter, `"edited": true` schützt einen Eintrag vor dem Überschreiben, eigene Endpunkte mit `"source": "user"`).
   Ohne Netz gelten Cache bzw. eingebaute Anbieter. Jeder kostenlose Anbieter mit Key wird automatisch genutzt – Key aus der
   Umgebung (`GROQ_API_KEY`, `GEMINI_API_KEY`, `MISTRAL_API_KEY`, `NVIDIA_API_KEY`, `CEREBRAS_API_KEY`, `COHERE_API_KEY`,
   `ZAI_API_KEY`, `OPENROUTER_API_KEY` …, allgemein `<ANBIETER>_API_KEY`), aus Shell-Dateien oder in der Karte
   „Modell-Erkennung“ → ANBIETER (gespeichert als `provider.<slug>.key` in `config.properties`, 0600). Dort auch:
   Anbieter an/aus und **Eigener Endpunkt** (OpenAI-kompatible URL + optional Key + Modell).
   **Hugging Face Inference Providers** ist eingebaut (`https://router.huggingface.co/v1`): Token `hf_…` unter ANBIETER →
   „Hugging Face“ eintragen oder als `HF_TOKEN` setzen – dann lädt CLAUDiA die Chat-Modelle über `GET /v1/models` (Tools,
   Vision und Kontext aus den Angaben der Hosting-Partner; nur „live“-Modelle). Standard-Auswahl oben: `Qwen/Qwen2.5-Coder-32B-Instruct`,
   `meta-llama/Llama-3.3-70B-Instruct`, `Qwen/Qwen3-Coder-480B-A35B-Instruct`, `deepseek-ai/DeepSeek-V3-0324`.
   Neben awesome-freellm-apis liest CLAUDiA auch **mnfst/awesome-free-llm-apis** (`data-json …/data.json`, standardmäßig aktiv,
   oder dessen README im Abschnitt-Format `### Anbieter` + `Base URL: …` + Modelltabelle) – so kommt z. B. **Kilo Code**
   (`https://api.kilo.ai/api/gateway`, ohne Key) automatisch hinzu.
   **Katalog-Quellen** stehen frei editierbar in `~/.config/claudia/catalog_sources.txt` (bzw. „Einstellungen → Modelle & Katalog“ →
   „Katalog-Quellen bearbeiten“ im großen Editor): eine Quelle je Zeile `status <url>` (JSON im `status.json`-Format) oder `readme <url>` (Markdown),
   `data-json <url>` (JSON im `data.json`-Format von mnfst), `https://…` oder lokale Datei `file:///…`; mit `#` abschalten, eigene Quellen einfach ergänzen. Fällt eine Quelle weg oder
   ist man offline, arbeitet CLAUDiA mit Cache, eigenen Endpunkten, Ollama/LM Studio und lokalen CLIs weiter.

**Erreichbarkeits-Check (3 Strikes → ★):** Unter „Einstellungen → Modelle & Katalog“ → ERREICHBARKEIT das Intervall wählen
(**Aus / 7 / 14 / 30 Tage**, Standard 30) oder **Jetzt prüfen** (mit Fortschrittsbalken). Geprüft wird netzschonend: je
Anbieter ein `GET /models` mit 300 ms Pause; anonyme Modelle, die dort nicht gelistet sind, bekommen einen minimalen Ping
(`max_tokens = 1`); CLI-Programme werden auf ihre Programmdatei geprüft. `404`, `410`, Verbindungsfehler, Timeout oder „nicht
mehr gelistet“ erhöhen `consecutiveFailures` um 1, ein Erfolg setzt auf 0 zurück; `429` und andere vorübergehende Fehler zählen
nicht – ebenso ein Lauf ganz ohne Netz (kein Cloud-Anbieter antwortet). Ausnahme „anonyme“ Modelle (ohne Key): Sie bekommen
immer den Mini-Ping, und `401`/`403` („sign in required“, z. B. Kilo Code) zählt bei ihnen als Ausfall; trägt man später einen
Key für den Anbieter ein, wird dieser Zähler zurückgesetzt. Ab 3 Fehlversuchen in Folge steht `★` vor dem Namen
und das Modell wandert im Dropdown ganz nach unten in die Gruppe **NICHT ERREICHBAR (★)**; es wird nicht mehr vorgewählt und
nicht als Ausweichmodell genutzt. Antwortet es wieder, ist es automatisch zurück. Stand: `~/.config/claudia/model_health.json`.

**Modelle je Anbieter & einzelne LLMs ausschließen:** Unter „Einstellungen → Modelle & Katalog“ → ANBIETER klappt ein Klick
auf den Anbieternamen (`▸`/`▾`, mit Anzahl wie `14 Modelle · 2 ausgeschlossen`) die Liste seiner erkannten Modelle auf –
auch für Quellen ohne Katalog-Eintrag (Ollama, LM Studio, FreeLLMAPI-Gateway, CLI-Backends). Jede Zeile zeigt die ID und
kompakte Kennzeichen `Tools`, `Vision`, Kontext (`32K`, `128K`, `1M`), `Anonym` bzw. `★ Nicht erreichbar` sowie einen Schalter
**Aktiv ↔ Ausgeschlossen**. Ausgeschlossene Modelle fehlen im Modell-Dropdown, werden nie vorgewählt und nie als
Ausweichmodell (`429`/`401`) genutzt, bleiben aber in der Anbieter-Liste zum Wiedereinschalten. Gespeichert in
`~/.config/claudia/excluded_models.txt` (ein `ANBIETER:modell` je Zeile).

Das Modell-Dropdown ist nach Fähigkeit und Verfügbarkeit gruppiert: **Lokal** → **Kostenlos mit Key · Tools & Coding** →
**Anonym · ohne Anmeldung** → **Weitere kostenlose** → kostenpflichtig; je Modell Kennzeichen `Tools`, `Coding`, `Reasoning`,
`Vision` und Kontext (`128K`, `1M`). Vorwahl ohne Einstellung: lokal → kostenlos mit Key (Coder zuerst) → anonym.
Bei HTTP 429 – und bei HTTP 401/403 eines „anonymen“ Modells, das doch eine Anmeldung verlangt – weicht CLAUDiA sofort auf das nächste kostenlose, möglichst Tool-fähige Modell aus – anbieterübergreifend
(z. B. OpenRouter → Groq → OVHcloud anonym). Nennt ein Anbieter eine kurze Wartezeit („retry in 45 seconds“), wartet
CLAUDiA notfalls einmal so lange. Umschalten über die Modell-Leiste oben; die Wahl wird gemerkt.

### Lokale CLI-Programme (Claude CLI, Codex, Gemini, eigene Skripte)
Lokale CLI-Programme lassen sich als Modelle nutzen – frei konfigurierbar in `~/.config/claudia/cli_backends.txt` (wird beim
Start als Vorlage angelegt; auch über „Einstellungen → Modelle & Katalog“ → „CLI-Backends bearbeiten“ im großen Editor, Änderungen greifen sofort):
```text
Claude CLI (Abo) | claude-sonnet=sonnet, claude-opus=opus, claude-haiku=haiku | claude -p --model {model} --output-format text --permission-mode acceptEdits --add-dir {dir} -- {prompt}
# Codex CLI | gpt-5-codex | codex exec -m {model} {prompt}
# Gemini CLI | gemini-2.5-pro | gemini -p {prompt} -m {model}
```
- Je Zeile `Name | Modelle | Befehl`; `anzeige=wert` zeigt `anzeige` im Dropdown und setzt `wert` für `{model}` ein.
  Platzhalter: `{model}`, `{prompt}` (fehlt er, geht der Prompt über stdin), `{dir}` (Arbeitsordner). `#` schaltet eine Zeile ab.
  `--` vor `{prompt}` verhindert, dass Optionen mit mehreren Werten (z. B. `--add-dir`) den Prompt als weiteren Wert schlucken;
  fehlt es in einer älteren Datei hinter einer solchen Option, ergänzt CLAUDiA es beim Aufruf (und „Prüfen“ weist darauf hin).
- Für `claude -p` ergänzt CLAUDiA standardmäßig `--allowedTools` (`Read`, `Edit`, `Write`, `Glob`, `Grep` sowie `./gradlew`,
  `./build-release.sh`, `git status/diff/log/add/commit/push`, `gh release/workflow/run`, `python3`), damit Build-, Git- und
  Release-Schritte in jedem Projektordner ohne Rückfrage laufen. Abschalten: `cli_allowed_tools=false` in `config.properties`;
  setzt die Befehlszeile selbst `--allowedTools`, bleibt sie unverändert.
- **Live-Fortschritt (neu in 0.9.17):** Für `claude -p` startet CLAUDiA standardmäßig mit `--output-format stream-json --verbose`
  (ein vorhandenes `--output-format …` wird ersetzt), wertet die JSON-Zeilen live aus und zeigt jeden Werkzeugschritt kompakt in
  der Statusanzeige des Tabs – z. B. `▸ CLI · Read App.kt`, `▸ CLI · Edit CloneWizard.kt`, `▸ CLI · Bash ./gradlew test`. Als
  Chat-Antwort gilt am Ende der `result`-Text (Fallback: Textblöcke der Antwort bzw. normale Textausgabe). Abschalten über
  „Einstellungen → Modelle & Katalog“ → „Live-Fortschritt für claude-CLI“ oder `cli_live_progress=false` in `config.properties`;
  dann – wie bei allen anderen CLI-Programmen – die ruhige Anzeige `▸ Denke nach … (Schritt 1/80)` wie bisher.
- Nur Programme, die im `PATH`, unter `~/.local/bin` oder am angegebenen Pfad (`/…`, `~/…`) ausführbar sind, erscheinen im
  Dropdown – jedes als eigene Gruppe unter seinem Namen (z. B. **CLAUDE CLI (ABO)**).
- Aufruf ohne Shell im aktuellen Arbeitsordner (der Prompt kann also nie als Befehl ausgewertet werden); CLAUDiA liest dafür
  keine Tokens oder Anmeldedaten aus Dateien. Der Stopp-Knopf beendet den laufenden Prozess.
- **Wichtig:** Mit einem CLI-Modell führt das jeweilige Programm Werkzeugaufrufe selbst aus – mit seinen eigenen Werkzeugen,
  MCP-Servern und Berechtigungen (bei Claude: `acceptEdits` erlaubt Dateiänderungen im Arbeitsordner). CLAUDiAs Werkzeuge und
  Freigabe-Dialoge gelten dafür nicht; CLAUDiA meldet das beim Umschalten. Kein automatisches Ausweichen auf andere Modelle,
  `query_model` nutzt CLI-Modelle nicht.

## Oberfläche: Cockpit & Einstellungen
Die **Kopfleiste** ist ruhig und neutral (Theme-Fläche) mit feiner 2-dp-Akzentlinie darunter; darin Signet, die
kompakte Modell-Auswahl (340–500 dp; das ausgeklappte Menü ist 520–760 dp breit und zeigt jeden Eintrag zweizeilig: vollständiger
Name, darunter Anbieter · Zugang · Tools · Vision · Kontext), direkt daneben das Icon **↻** (Modelle neu suchen), rechts vier rahmenlose Menüpunkte in fester Reihenfolge: Zahnrad **⚙ Einstellungen** (`Strg+,`), Wecker **Zeitplan** (`Strg+T`), **?** **Handbuch** (`F1`) und **Über** (`Strg+I`; macOS jeweils `⌘`) – Icons ohne Text, Bedeutung und Kürzel im Tooltip (neues Gespräch: Papierkorb, ganzes Gespräch kopieren: Kopier-Icon in der GESPRÄCH-Leiste). Die Seitenleiste zeigt unter **ARBEITSORDNER** nur den gewählten Ordner, keine Git-Repositories der Festplatte. Alle
Karten – Gespräch, Cockpit, Einstellungen, Admin-Overlay und Dialoge – nutzen dieselbe Komponente `BauhausCard` im ruhigen
meshchōsei-Stil: neutrale Fläche, feiner Rahmen, links ein vertikaler 4-dp-Bauhaus-Farbbalken, Titel in Textfarbe.

**Chat-Tabs:** Unter der Kopfleiste eine schlanke Tab-Leiste mit **+** (neuer Tab), **×** ab zwei Tabs und Titel aus der
ersten Nachricht (Doppelklick = umbenennen). Bei vielen Tabs scrollt die Leiste inline (Pfeile, Mausrad, Ziehen) und hält den aktiven Tab sichtbar. Jeder Tab hat eigenes Gespräch, Modell, Arbeitsordner und eigenen Agenten-Lauf –
ein Build in Tab 1 läuft im Hintergrund weiter, während in Tab 2 ein anderes Gespräch läuft. Status-Quadrat im Tab: blau
pulsierend = arbeitet, gelb = wartet auf Freigabe, grün = neu fertig. Offene Tabs stehen in `~/.config/claudia/tabs.json`
(0600) und kommen nach einem Neustart wieder.

Die schmale rechte Spalte ist eine ruhige **Status- & Schnellzugriffsleiste** ohne eigenen Einstellungs-Kasten; ein Klick in
den MCP- bzw. Klon-Abschnitt springt direkt zum passenden Reiter der Einstellungen. Status-Karten: Arbeitsordner & Git-Branch (mit
Ordner-Symbol zum Wechseln), MCP-Server (eingehend + externe, mit Status-Punkten), externe Hinweise (nur wenn vorhanden) und
CLAUDiA-Klone (Anzahl & Status); unten fest Design, Paletten, DE/EN und `🄯 2026 AHGH`. Das Zahnrad **⚙** oben in der
Kopfleiste (auch `Strg+,` oder `F2`) öffnet ein großes, zweispaltiges Overlay über dem Gespräch – links die Kategorien, rechts der Inhalt:
1. **Modelle & Katalog** – Anbieter-Keys, FreeLLMAPI (Schalter, URL, Token), Erreichbarkeits-Check (★), Katalog-Quellen und
   CLI-Backends im großen Editor, eigener Endpunkt.
2. **MCP & Vernetzung** – eingehender MCP-Server (URL + Token) und externe MCP-Server (hinzufügen, testen, entfernen).
3. **Klone** – LAN-Modus, Team-Secret, Remote-Klone, abgesicherte Klone und Setup umziehen.
   Das Gedächtnis (`memory.md` global & Projekt) liegt seit 0.9.34 unter **Profile & Sitzungen**, zusammen mit
   Arbeitsprofilen, Sitzungssuche und Vorlagen.
4. **Sicherheit** – Schalter „Im Nutzerverzeichnis automatisch erlauben“ und die Regeln
   (ohne Dialog / immer mit Dialog) im Überblick.
Design, Palette und Sprache (DE/EN) stellst du unten rechts im festen Fußbereich um.

Schließen mit **Fertig** oder `Esc`; die zuletzt gewählte Kategorie bleibt gemerkt. Die „… verwalten“-Links im Cockpit
springen direkt in die passende Kategorie.

## Erststart: nackt oder Starter-Paket
Eine frische Installation startet **nackt**: nur lokale LLMs (Ollama, LM Studio, llama.cpp, CLI-Backends) und Anbieter mit
eigenem Key – anonyme Online-Anbieter und der Live-Katalog werden nicht angefragt (`online_sources=off`; Schalter
„Freie Online-Quellen nutzen“ unter Einstellungen → Modelle & Katalog). Findet CLAUDiA keinen Online-Key, bietet ein Dialog einmalig an: **„Freie Quellen &
Starter-Setup laden“** (freie Katalog-Quellen, Ausschluss von Platzhalter-/Test-/Nicht-Chat-Modellen per Muster, CLI-Vorlage,
Befehle `/review`, `/status`, `/git-summary`, `/explain`, `/tests`, `/fix`) oder **„Selbst einrichten“**. Dieselbe
Konfiguration liegt als [`claudia-starter-config.zip`](claudia-starter-config.zip) bei („Setup importieren“).
Im nackten Zustand liest CLAUDiA auch keine Keys aus Umgebung oder `~/.bashrc` – nur selbst eingetragene; der Dialog ist über
*Einstellungen → Modelle & Katalog* → „⚙ Einrichten – Starter-Setup …“ jederzeit erreichbar.
`./build-release.sh` baut Tests, Desktop-`.deb`, Headless-Pakete, Starter-ZIP und `SHA256SUMS` nach `build/release/`.

## Headless-Paket fürs LAN (`claudia-headless`)
`claudia-headless_2.0.2_amd64.deb` / `.tar.gz`: CLAUDiA ohne Fenster und ohne Desktop-Abhängigkeiten (nur `libc6`, eigene
Java-Laufzeit), Befehl `claudia-headless`, systemd-Dienst `claudia-headless.service` (installiert, nicht gestartet; Optionen
in `/etc/default/claudia-headless`). Mit **`--no-auth`** (oder `lan_no_auth=true`) nimmt der Klon Anfragen aus privaten Netzen
(`127.0.0.1`, `10/8`, `172.16/12`, `192.168/16`) **ohne Token** an und sperrt alle übrigen Absender strikt (403) – nur in
vertrauenswürdigen Netzen nutzen. In der Mutter lässt sich so ein LAN-Klon ohne Token eintragen oder per **„LAN-Klone
suchen“** im eigenen Subnetz (Ports 47920–47935) finden.

## Hilfe, Tastenkürzel & eigene /slash-Befehle
**„?“** oben rechts oder **F1** öffnet die eingebaute Hilfe über dem Gespräch: eigene /befehle, Tastenkürzel, alle Werkzeuge
der Schwester und MCP-Werkzeuge (live aus der laufenden App), Kommandozeile, Dateien & Orte und das komplette
[`HANDBUCH.md`](HANDBUCH.md) – mit einer Suche über alles. `Esc` schließt.

Kürzel stehen nicht auf den Knöpfen, sondern in deren **Tooltips**: Jedes Layout-Symbol (`1`, `2`, `3`, `2×2`), der
Seitenleisten-Schalter `◧`, das Ordner-Symbol `📁`, die Tab- und Kachel-Knöpfe (`+`, `↺`, `✎`, `⚙`, `←`, `×`), Senden/Stopp, die
Menüpunkte der Kopfleiste und die Kategorien der Einstellungen zeigen beim Überfahren eine Sprechblase mit Beschreibung und
Kürzel, z. B. *„2 Tabs nebeneinander (Strg+Umschalt+2)“* oder *„Seitenleiste einklappen (Strg+Umschalt+B)“*. Die Blase liegt
nie auf dem Element und lässt jeden Klick durch.

Die **vollständige Liste aller Kürzel** steht unter **Einstellungen → Oberfläche & Darstellung → Alle Tastenkürzel** (auch in
der Hilfe, `F1`). Darüber sind die belegbaren Kürzel änderbar – mit 1-Klick-Vorgaben **Linux / Windows (Ctrl)**,
**macOS (Meta/Cmd)**, **Individuell**, „Auf Standard zurücksetzen“, Aufzeichnen per Klick + Tastendruck und Hinweis bei
Doppelbelegung (`shortcuts.json`).

**Belegbar** (Linux-Vorgabe; macOS siehe Handbuch):

| Taste | Wirkung |
|---|---|
| `Strg+N` | Neuer Chat |
| `Strg+L` | Chat leeren |
| `Esc` | laufende Antwort abbrechen |
| `Strg+M` | Modell-Auswahl öffnen |
| `Strg+,` | Einstellungen öffnen |
| `F1` | Hilfe / Handbuch öffnen bzw. schließen |
| `Strg+Umschalt+C` | Gesamten Chat kopieren |
| `Strg+Umschalt+I` | Eingabefeld fokussieren |
| `Strg+T` | Zeitplan öffnen |
| `Strg+I` | „Über“-Dialog öffnen bzw. schließen |
| `Strg+Umschalt+1` | Einzelansicht (1 Tab) |
| `Strg+Umschalt+2` | 2 Tabs nebeneinander |
| `Strg+Umschalt+3` | 3 Tabs nebeneinander |
| `Strg+Umschalt+4` | 4 Tabs im 2×2-Raster |
| `Strg+Umschalt+B` | rechte Seitenleiste ein-/ausklappen |

**Fest:**

| Taste | Wirkung |
|---|---|
| `F2` | Einstellungen öffnen bzw. schließen |
| `F11` / `Strg+Umschalt+M` | Multi-Tab-Arbeitsmodus ein/aus |
| `Alt+M` | Modell-Auswahl öffnen bzw. schließen |
| `Strg+O` | Arbeitsordner wechseln |
| `Strg+R` | Modelle neu laden |
| `Esc` | oberstes Overlay schließen (Modell-Auswahl, Editor, Klon-Admin, Hilfe, Einstellungen) – sonst laufende Antwort abbrechen |
| `Strg+Umschalt+T` / `Strg+W` | Chat-Tab öffnen / schließen |
| `Strg+Tab`, `Strg+Bild↓` / `Strg+Umschalt+Tab`, `Strg+Bild↑` | nächster / vorheriger Chat-Tab |
| `Alt+←` / `Alt+→` | Tab-Leiste: vorheriger / nächster Tab (mit Fokus auf der Leiste auch ohne `Alt`) |
| `Enter` / `Esc` | Tab umbenennen (Doppelklick auf den Tab): übernehmen / abbrechen |
| `Strg+Enter` | **Nachricht senden** (bei laufendem Auftrag: in die Warteschlange) |
| `Enter`, `Umschalt+Enter` | **Zeilenumbruch** im Eingabefeld (senden nur mit `Strg+Enter`) |
| `/` am Anfang der Eingabe | eigener /befehl – `/help` listet alle |
| `Bild↑`/`Bild↓`, `Pos1`/`Ende`, `↑`/`↓` | Gespräch scrollen (Pfeile und Pos1/Ende mit Fokus im Verlauf oder bei leerem Eingabefeld, sonst `Strg+Pos1`/`Strg+Ende`); während einer Antwort scrollt der Verlauf mit, solange er ganz unten steht |
| `Strg+C` | markierten Verlaufstext kopieren |
| `↑`/`↓`, `Bild↑`/`Bild↓`, `Pos1`/`Ende`, `Enter`, `Esc` | in der offenen Modell-Auswahl: wählbares Modell markieren, übernehmen, schließen |
| `Alt+W` | Modell-Auswahl im Klon-Modus: nur wählbare Modelle |
| `Strg+S`, `Strg+Z`, `Strg+Y` / `Strg+Umschalt+Z` | Editor: speichern, rückgängig, wiederholen |
| `Enter` | einzeilige Felder (Modell-ID, Warnlimit …): übernehmen |
| `Strg+Enter`, `Strg+S`, `Strg+W` | Code-Fenster: Änderung prüfen, speichern, schließen |
| `↑`/`↓`, `Bild↑`/`Bild↓`, `Pos1`/`Ende`, `Enter`, `Rücktaste`, `Strg+Enter`, `Esc` | Datei- und Ordnerauswahl: markieren, öffnen, übergeordneter Ordner, Auswahl übernehmen, schließen |

**Zeitplan (Automationen):** Einstellungen → **Befehle & Zeitplan** (oder Wecker-Icon rechts in der Kopfleiste, `Strg+T`): Aufgaben mit Name, Prompt,
Ziel-Instanz (`Mutter (lokal)` oder Klon wie `bunker`/`vserver`), **Feste Uhrzeit** oder **Zeitbereich** und Tagen
(`Täglich`, `Mo–Fr`, `Sa–So`) – einmal pro Tag, auch headless auf Klonen, **▶ Jetzt ausführen** zum Testen, Ergebnisse als
`[Zeitplan · Name]` im Verlauf (`schedules.json`; für Klone `clone_list_schedules`/`clone_save_schedule`/`clone_delete_schedule`).

**Neu in 0.9.30:** Wiederkehrende Klon-Aufträge bekommen mit `start_at` (`HH:MM`, Ortszeit des Klons) einen festen Taktanker
(`08:00, 10:00, 12:00 …`, ohne Drift) und lassen sich mit `schedule_task` `update` oder **✎** ändern, ohne den Zeitplan zu
verlieren. Aufgaben auf der Mutter können statt zur Uhrzeit **„Nach Klon-Ergebnis“** anlaufen und die Antwort
weiterverarbeiten (Details und Sicherheitshinweis im Handbuch).

**Wiederkehrende Klon-Aufträge (neu in 0.9.15):** Mit dem Werkzeug **`schedule_task`** (`list`, `add`, `remove`) gibt die Mutter einem
Klon (z. B. `claudia-clone-v01`) einen Prompt mit Intervall in Minuten (`120` = alle 2 Stunden). Der Headless-Klon speichert die
Aufträge dauerhaft in seinem Arbeitsverzeichnis (`~/.config/claudia/clone/schedules.json`), führt sie im eingebauten
Hintergrund-Scheduler selbstständig mit seinem Modell aus und legt jedes Ergebnis in seine Outbox (`clone/outbox/`). Die
Desktop-CLAUDiA holt die Outboxen verbundener Klone alle 30 s still ab, markiert die Ergebnisse als zugestellt und zeigt sie
automatisch als neue Nachricht im eigenen Tab **`KLON · <klon-id>`** – mit Ungelesen-Punkt und Desktop-Hinweis.

**Ab 0.9.19:** In der Klon-Verwaltung zeigt jeder verbundene Klon seine wiederkehrenden Aufträge (Name, Intervall) mit einem **×** zum Löschen. Abfragen und Löschen laufen immer über `schedule_task` (`list` / `remove`), nicht über die Datei `schedules.json`.

**Klone gezielt nutzen:** `delegate_task` spricht Klone per ID, Anzeigename (auch ohne Zusatz wie „ (SSH-Tunnel)“), Hostname oder eindeutigem
Namensteil (`vserver`, `bunker`) an, wartet standardmäßig 60 s auf das Ergebnis, kann je Auftrag ein Modell
aus dem Katalog des Klons vorgeben (`model`, Standard bleibt) und verbindet offline gemeldete Klone vorher automatisch neu.

**Eigene /slash-Befehle (Makros):** Textdateien `<name>.md` oder `<name>.txt` in `~/.config/claudia/commands/` (global) bzw.
`<Arbeitsordner>/.claudia/commands/` (Projekt, hat Vorrang). `/<name> [Zusatztext]` im Eingabefeld lädt die Datei als Aufgabe;
`{{input}}` wird durch den Zusatztext ersetzt (ohne Platzhalter wird er angehängt). Beim allerersten Start legt CLAUDiA drei
Beispiele an: `/review [Fokus]`, `/status`, `/git-summary`. **`/help`** listet alle Befehle im Gespräch; beim Tippen von `/`
erscheinen passende Befehle als Vorschläge über dem Eingabefeld. Unbekannte Befehle werden nicht gesendet.

## Dateien & Bilder anhängen
Dateien per **Drag & Drop** aufs Gespräch ziehen oder über die **Büroklammer** links vom Eingabefeld wählen. Sie erscheinen
als kleine, entfernbare Chips über dem Eingabefeld (höchstens 10 je Nachricht).
- **Text, Code, Logs** (`.txt`, `.md`, `.log`, `.json`, `.csv`, `.kt`, `.py`, `.sh` …, bis 5 MB, ab 100 000 Zeichen gekürzt)
  hängen als markierte Blöcke `--- Anhang: Name (Pfad, n Zeilen) ---` mit Code-Block an der Nachricht.
- **Bilder** (`.png`, `.jpg`, `.webp`, `.gif`, bis 8 MB) gehen bei multimodalen Modellen (Kennzeichen „Vision“) als
  Bild-Content-Part (`image_url`) mit. Reine Text-Modelle bekommen stattdessen einen klaren Hinweis, und im Gespräch steht,
  dass die Bilder nicht übertragen wurden.

## Setup umziehen (Export & Import)
Unter **Einstellungen → Klone → Setup umziehen**: **Setup exportieren (.zip)** sichert `config.properties`
(inkl. externer MCP-Server), `catalog_sources.txt`, `cli_backends.txt` und das globale `memory.md`; **Setup importieren (.zip)**
stellt sie auf einem anderen Rechner oder einer TV-Box mit CLAUDiA-Klon wieder her. Keys und Tokens (Anbieter-Keys,
FreeLLMAPI-Token, Team-Secret, Tokens externer MCP-Server) bleiben standardmäßig draußen – oder sie wandern mit
„Keys verschlüsselt mitnehmen“ AES-256-GCM-verschlüsselt (Passwort ≥ 8 Zeichen, PBKDF2) mit. Das eigene MCP-Token, der
Arbeitsordner und der Pfad des Hintergrundbilds bleiben immer auf dem jeweiligen Rechner.
Seit 0.9.34 (**Einstellungen → Backup & Restore**) als Komplett-Backup: zusätzlich geplante Aufträge (`schedules.json`),
Prompt-Vorlagen (`prompt_templates.json`), das Arbeitsprofil und – nur mit verschlüsselten Keys – die gebauten Klone (`clones.enc`).

## Neu in 2.0.2

- **Modularisierte Architektur:** Die beiden größten Quelldateien `Claudia.kt` (Kern) und `ui/App.kt` (Oberfläche) sind in
  thematische Dateien aufgeteilt, z. B. `ClaudiaTabActions.kt`, `ClaudiaSchedules.kt`, `ui/ChatPane.kt` und `ui/TopBar.kt`.
  Ein reines Wartungs-Release: Bedienung, Aussehen und gespeicherte Daten bleiben unverändert.

## Neu in 2.0.1

- **Standard-Hintergrundbild korrigiert:** Das mitgelieferte Bild zeigt jetzt die Tarantel mit dem roten „CLAUDiA“-Pfeil. In den
  Paketen von 2.0.0 steckte noch die vorherige Variante ohne Pfeil. Ein selbst gewähltes Bild bleibt unverändert.

## Neu in 2.0.0

- **Code-Fenster je Tab:** Das Symbol „Code prüfen“ im Kopf jedes Gesprächs öffnet den Code-Inspektor, der fest zu diesem Tab
  und seinem Arbeitsordner gehört. Andere Tabs sehen und steuern ihn nicht; er schließt mit seinem Tab.
- **Andocken und Herauslösen:** In der Einzelansicht steht der Code-Inspektor neben dem Gespräch (1/3 zu 2/3) und lässt sich als
  eigenes Fenster herauslösen und zurückholen. Bei mehreren Kacheln öffnet er sich gleich als eigenes Fenster.
- **Dateibaum:** zeigt den Arbeitsordner mit Änderungszeit, aktualisiert sich selbst und kennzeichnet blau, was das Modell
  dieses Tabs in der Sitzung angelegt oder geändert hat. Build- und Cache-Ordner sind einblendbar. Eingeklappt bleibt ein
  schmaler Streifen, der neue Änderungen des Modells mit einem blauen Punkt meldet.
- **Nach dem Neustart:** Geöffnete Code-Inspektoren sind wieder da, angedockt oder als eigenes Fenster wie zuvor.
- **Ruhiger Start:** Gleiche Statusmeldungen erscheinen nur einmal; der Anbieter-Katalog meldet sich nur bei geänderten Daten.
- **Ziehbare Trennlinien:** Die Breite von Gespräch, Dateibaum und Editor lässt sich mit der Maus ändern; ein Doppelklick
  stellt die Standardbreite wieder her.
- **„Folge der KI“:** Das Code-Fenster springt zu der Datei, die das Modell dieses Tabs gerade schreibt, zeigt den Text schon
  beim Entstehen und kennzeichnet neue Zeilen blau am Rand. Das gilt auch für CLI-Programme und Shell-Befehle: Ihre
  Änderungen erscheinen schon während des Laufs. Bei eigenen ungespeicherten Änderungen pausiert es.
- **Editor:** Zeilennummern und Farben für Kotlin, Java, Python, XML, JSON, Shell, HTML/CSS/JS und Markdown;
  ungespeicherter Text wird nie stillschweigend ersetzt.
- **Hintergrundbild:** eigenes PNG, WebP oder JPG wählen, an neun Positionen ausrichten, zum Standardbild zurückkehren oder
  abschalten. Es wächst und schrumpft mit dem Fenster (Bildgröße 25 bis 150 %) und lässt sich auf das Hauptfenster
  beschränken. Hinter Texten wird das Bild gedämpft, damit sie in Hell und Dunkel lesbar bleiben.
- **„Änderung prüfen“:** speichert deine Änderung und schickt sie mit Pfad, Diff und Prüfauftrag an das Modell genau dieses Tabs.
- **Datei- und Ordnerauswahl:** ein eigenes, frei verschiebbares Fenster für Arbeitsordner, Anhänge, Hintergrundbild und
  Setup-Archive, in Hell und Dunkel gleich. Hauptfenster und laufende Aufträge arbeiten währenddessen weiter. Mit Pfadfeld, Schnellzugriff, „Neuer Ordner“, Filter nach Dateityp und voller Tastatur-Bedienung.

## Neu in 1.6.0

- **Eigene Fenster:** Tabs und Kacheln lassen sich als native Einzel-Fenster herauslösen (zweiter Monitor) und wieder
  zurückholen. Gespräch, laufende Antwort, Einstellungen und Design bleiben dieselben.
- **Tab-Einstellungen:** `⚙` an jedem Tab für Modell, Sparmodus, Arbeitsprofil und Ordner; ein neuer Tab öffnet sie gleich.
- **Anbieter-Auswahl:** in der Kopfzeile **ALLE** oder ein einzelner Anbieter; scheitert ein Modell-Abruf, steht der Grund dabei.
- **Modelllisten:** vollständige Listen je Anbieter (auch Google Gemini), die letzte Liste hilft bei Netz- oder Serverfehlern.
- **Automatische Neuversuche:** bei Zeitüberschreitung, Netzfehlern und HTTP 429/500/502/503/504 bis zu zweimal.
- **Hintergrundbild:** `background.png` unten links, Deckkraft von 10 bis 100 % regelbar; ein eigenes Bild ersetzt es.
- **Einheitliche Scrollbalken:** 6 px in allen Bereichen.

## Neu in 1.5.3

- **Schleifenschutz:** Ruft das Modell exakt denselben Werkzeugaufruf (Name und normalisierte Parameter) direkt nochmals auf,
  wird er nicht erneut ausgeführt; das Modell bekommt stattdessen einen Hinweis, das vorhandene Ergebnis oder
  `search_in_files` zu nutzen. Beim dritten identischen Aufruf in Folge bricht die Aufgabe mit einer verständlichen Meldung
  ab, statt alle Schritte zu verbrennen. Gesperrte oder abgelehnte Aufrufe behandelt weiterhin die Sperr-Bremse.
- **Prompt-Vorlagen bearbeiten:** Der Stift öffnet Titel und Text direkt unter dem Eintrag; „Speichern“ ersetzt die Vorlage
  an derselben Position, „Abbrechen“ verwirft die Änderung. Löschen jetzt als Papierkorb-Symbol.

## Neu in 1.5.2

- **Kacheln umordnen:** Das Pfeil-Symbol `←` vor dem `×` schiebt eine Kachel um eine Position nach links; die erste wandert
  ans Ende. Im 2×2-Raster geht es von unten rechts über unten links und oben rechts nach oben links. Die Reihenfolge bleibt
  über den Neustart erhalten.
- **LAN-Erkennung:** Gerade gefundene Instanzen gehen beim gleichzeitigen Aufräumen der Liste nicht mehr verloren.

## Neu in 1.5.1

- **Git-Repository-Monitor:** meldet neue Issues, Kommentare und Pull/Merge Requests von **GitHub**,
  **Codeberg/Gitea/Forgejo** und **GitLab**, auch von selbstgehosteten Servern. Nur lesend, mit ETag-Caching, Filter für
  eigene Kommentare und auf Wunsch Weiterleitung an einen aktiven Kanal.
- **Lesbares Handbuch:** `HANDBUCH.md` mit kurzen Absätzen und Schritt-für-Schritt-Listen; der Block-Renderer der App
  setzt Handbuch, Datenschutz, Lizenz und Suchtreffer mit klaren Abständen.

## Neu in 1.5.0

- **Nachrichtenkanäle:** **Matrix** (v3 Client-API, `matrix.to`-Links direkt einfügbar, eigener Tab), **ntfy**, **E-Mail**
  (IMAP/SMTP, für Shared Hosting mit abweichendem TLS-Zertifikat), **Telegram** und **MeshCore** (über den MCP-Server von
  meshchōsei). Kompakter Status **KANÄLE** in der Seitenleiste; die Einstellungsseite speichert selbst und hat je Kanal
  einen Live-**Test**.
- **Klon-Admin und Tochter-Identität:** Live-Status und Fernsteuerung über MCP (`get_clone_status`,
  `update_clone_config`), ausgewählte Kanäle mit eigenen Zugangsdaten der Schwester mitgeben, Rufname der Instanz
  (`clone.displayName`), Ablaufzeit (`clone.expires.at`) und Notfall-Bereinigung (`/wipe <PIN>`).
- **Token-Sparmodus und Cache-Read:** reiner Chat ohne Werkzeug-Schema (global, je Tab, je Kanal); Zähler getrennt nach
  Neu-Input, Cache-Read und Output.
- **Prompt-Warteschlange:** **Anhängen** (`Strg+Enter`) bei laufendem Auftrag, Einträge einzeln löschbar, Schutzabfrage
  beim Schließen eines Tabs mit wartenden Aufträgen.
- **Oberfläche:** Das Eingabefeld wächst ruhig nach oben über das Gespräch, rahmenlose Symbole in der Seitenleiste,
  Ein/Aus-Schalter für den eigenen MCP-Server, Hinweise zu den Serverstandorten der KI-Anbieter.

## Neu in 1.1.1

- **Tooltips verdecken ihren Knopf nicht mehr:** Die Blase richtet sich nach dem Knopf statt nach dem Mauszeiger und
  erscheint darunter, ohne Platz darüber (schmale Seitenleiste: links daneben). Damit trifft der Klick auf „Senden“ auch
  am unteren Fensterrand. Verzögerung einheitlich 600 ms.

## Neu in 1.1.0

- **Tastenkürzel für Layout und Seitenleiste:** `Strg+Umschalt+1` / `2` / `3` / `4` schalten auf Einzelansicht, 2 oder 3 Tabs
  nebeneinander bzw. das `2×2`-Raster; `Strg+Umschalt+B` klappt die rechte Seitenleiste ein und aus (macOS: `⌘+Alt+1…4`,
  `⌘+Umschalt+B`). Alle fünf sind in den Einstellungen frei belegbar.
- **Tooltips mit Kürzel** an allen Layout-Symbolen, `◧`, `📁`, den Tab- und Kachel-Knöpfen (`+`, `↺`, `✎`, `⚙`, `×`),
  Senden/Stopp, den Menüpunkten der Kopfleiste und den Kategorien der Einstellungen – klickdurchlässig.
- **Vollständige Kürzel-Übersicht** unter Einstellungen → Oberfläche & Darstellung → *Alle Tastenkürzel*, gegliedert nach
  Fenster, Tabs, Eingabe & Senden, Verlauf, Modell-Auswahl und Editor (dieselbe Liste in der Hilfe, `F1`).
- `Strg+Enter` sendet jetzt auch mit der Enter-Taste des Ziffernblocks.

## Neu in 1.0.0

Der erste Meilenstein. Die wichtigsten Funktionen im Überblick:

- **Multi-Tab-Fenstermodus `1 / 2 / 3 / 2×2`** mit ein- und ausklappbarer Seitenleiste wie in Chrome. Die Layout-Symbole
  stehen in der Kopfzeile der Seitenleiste neben dem Klappschalter, eingeklappt untereinander unter `◧` und `📁`.
- **Benannte, wiederherstellbare Tabs** mit eigenen Tab-Preferences (Modell, Arbeitsordner, Arbeitsprofil, Werkzeuge,
  System-Prompt-Zusatz).
- **Token-Tracking** je Modell und je Tab, mit Reset und Warnlimit.
- **System-Check** für alle Klone (auch LAN/Remote) und die CLI-Harnesses mit Pfad und Version.
- **Arbeitsprofile** und **Komplett-Backup** samt Wiederherstellung.
- **Lizenz GPL-3.0** (Copyleft 🄯 2026 AHGH).

## Neu in 0.9.39

- **Schmale Kacheln:** Der Platzhalter im Eingabefeld bleibt einzeilig; unter 360 dp Kachelbreite (oder wenn der lange Text
  nicht passt) steht kurz „Aufgabe für CLAUDiA …“. Unter 360 dp werden Senden/Stopp zu Symbolen.
- **Leere Kachel:** neben `+ Neuer Chat-Tab` jetzt auch **Tab wiederherstellen** für geschlossene benannte Tabs.
- **Angezeigte Kachel:** nur noch Akzentbalken links und abgesetzte Titelleiste, keine Linie mehr darunter.
- **Tab-Preferences:** das aktive Modell steht oben (Globaler Standard oder Nur für diesen Tab) und ist in der Liste markiert.
- **Fenster & Tabs verwalten:** Klick auf den Eintrag öffnet den Tab; dahinter nur Stift (umbenennen) und Papierkorb (löschen).
- **Token-Tooltip im Fenstermodus:** Tab-Name und Zähler in der Kachel-Titelleiste zeigen dieselbe Blase wie die Tab-Leiste.
- **Eingeklappte Seitenleiste:** nur noch Aufklappen und Arbeitsordner (seit 1.0.0 darunter die Layout-Symbole).

## Neu in 0.9.38

- **Tab-Name direkt in der Leiste:** Doppelklick oder das Stift-Symbol im Tab, `Enter` übernimmt. Die Tab-Leiste ist rund ein
  Drittel größer. Der kleine Tab-Dialog (Zähler bzw. Klick auf den angezeigten Tab) hat nur noch Token-Reset und Warnlimit.
- **Tab-Preferences (`⚙` an benannten Tabs):** Modell, Arbeitsordner, Arbeitsprofil, Werkzeuge und ein eigener Zusatz zum
  System-Prompt – nur für diesen Tab.
- **Werkzeuge An / Aus** (Einstellungen → Profile & Sitzungen oder je Tab): Bei „Aus“ und beim Profil „Vorsichtiger Prüfer“
  wird kein `tools`-Schema an das Modell gesendet; `claude -p` startet ohne Werkzeuge.
- **Kopfzeile:** vier Layout-Symbole als Blatt-Umrisse (1, 2 bzw. 3 gestapelte Blätter, 2×2 Quadrate).
- **Rechte Seitenleiste:** das Seitenleisten-Symbol sitzt direkt an ihr; eingeklappt bleibt eine schmale Symbol-Leiste
  (seit 0.9.39 nur Aufklappen und Arbeitsordner).
- **Kacheln:** ruhiger 1-px-Rahmen; die angezeigte Kachel hebt nur ihre Titelleiste hervor. `×` in der Titelleiste, die
  Kachel eines geschlossenen Tabs bleibt leer.

## Neu in 0.9.37
- **Fenster & Tabs verwalten** (Einstellungen → Profile & Sitzungen): eine Karte listet alle offenen, arbeitenden, im
  Hintergrund weiterlaufenden und geschlossenen benannten Tabs mit Name, Status, Arbeitsordner, Modell, Token-Stand und Anzahl
  der Nachrichten – so geht kein Tab verloren. Je Eintrag: **Öffnen/Wechseln** (stellt geschlossene wieder her, holt
  Hintergrund-Tabs zurück), **Umbenennen** und **Endgültig löschen** (bei offenen/arbeitenden Tabs mit Sicherheitsabfrage).
- **Schutzabfrage beim Schließen (×, Strg+W) eines arbeitenden Tabs** mit vier Wahlmöglichkeiten: **Fenster so lassen** ·
  **LLM weiterlaufen lassen & Fenster zu** (der Auftrag läuft im Hintergrund fertig, das Ergebnis landet im benannten Tab bzw.
  im Sitzungsarchiv) · **Beenden & Fenster schließen** (benannte Tabs bleiben wiederherstellbar) · **Beenden & Tab endgültig
  löschen** (auch aus `named_tabs.json`).
- **Komplett-Backup** enthält jetzt auch `named_tabs.json` (geschlossene benannte Tabs samt Verlauf) und `token_stats.json`
  (Token-Zähler und Limits je Modell); nach dem Einspielen sind beide nur für den Nutzer lesbar.

## Neu in 0.9.36
- **Token-Zähler je LLM-Backend/Modell**: nach jeder Antwort werden Eingabe- und Ausgabe-Tokens einheitlich erfasst
  (`usage` bei OpenAI-kompatiblen Anbietern wie OpenRouter, Ollama, Lemonade, FreeLLMAPI, Kilo …; `usageMetadata` bei Gemini;
  `usage` aus `stream-json` bei der Claude CLI; sonst Schätzung ≈ 4 Zeichen je Token) und dauerhaft in `token_stats.json`
  gespeichert. Die LLM-Auswahl zeigt hinter jedem Modell den Gesamtverbrauch (z. B. `48,2k Tok`); ein Klick darauf klappt
  **Reset** und ein **Warnlimit** auf (`50000`, `50k`, `1,5M`). Ab 80 % wird der Zähler gelb, ab dem Limit rot – dazu ein roter
  Warnbalken über der Eingabe und einmalig ein Hinweis im Verlauf.
- **Token-Zähler je Tab**: jeder Tab zeigt seinen Verbrauch hinter dem Namen (`meshchosei · 12,4k`), Kacheln im Kachel-Kopf.
  Reicht der Platz nicht, verschwindet der Zähler; der Tooltip beim Überfahren zeigt dann sofort Name, Eingabe/Ausgabe/Gesamt
  und Limit. Klick auf den angezeigten Tab oder seinen Zähler öffnet das Tab-Popover: **Name**, **Reset** und **Warnlimit** des Tabs.
- **Benannte Tabs**: ein eigener, einmaliger Name (Tab-Popover oder Doppelklick) macht den Tab dauerhaft – beim Schließen
  landet sein kompletter Zustand (Name, Verlauf, Arbeitsordner, Modell, Arbeitsprofil, Token-Stand und -Limit) in
  `named_tabs.json`. Das Symbol **⟲** neben `+` listet geschlossene benannte Tabs: Klick öffnet wieder, × (zweimal) löscht endgültig.

## Neu in 0.9.35
- **Multi-Tab-Arbeitsmodus** (`F11` oder `Strg+Umschalt+M`): maximiert das Fenster und klappt die rechte
  Seitenleiste ein; das Seitenleisten-Symbol an der Leiste klappt sie bei Bedarf wieder auf. Ausschalten stellt die
  vorherige Fenstergröße und die Seitenleiste wieder her.
- **1, 2, 3 oder 2×2 Tabs gleichzeitig**: Layout-Knöpfe `[1] [2] [3] [2×2]` an der rechten Seitenleiste (auch ohne Arbeitsmodus). Jede
  Kachel hat einen eigenen Kopf (Tab-Wähler ▾, Live-Punkt, Modell), den vollen Verlauf und ein eigenes Eingabefeld; alle
  sichtbaren Tabs streamen gleichzeitig live weiter. Ein Klick in eine Kachel macht ihren Tab zum angezeigten Tab.

## Neu in 0.9.34
- **Klon-Status in CLAUDiA-KLONE**: unter jedem abgesicherten Klon `Port · geprüft HH:MM:SS` und ggf. der nächste Auftrag; ↻ oben rechts prüft sofort.
- **Arbeitsprofile**: Code-Werkstatt, Recherche & News, Vorsichtiger Prüfer – filtern freigabepflichtige Werkzeuge vor der Freigabe-Frage.
- **Sitzungssuche, Prompt-Vorlagen, Verlauf verdichten** unter Einstellungen → Profile & Sitzungen – dort liegt jetzt auch das Gedächtnis (global & Projekt); „Klone & Gedächtnis“ heißt nur noch **Klone**.
- **System-Check**: ssh, LLM-Backends, MCP-Server, alle Klone (auch LAN-/Remote-Klone wie `bunker`) mit Erreichbarkeit und Versionsabgleich sowie Schreibrechte auf einen Blick.
- **CLI-Agenten / Harnesses** im System-Check: Claude Code, Codex CLI, Hermes, Gemini CLI, Aider, OpenCode und Antigravity mit Pfad und Version. Gesucht wird auch außerhalb des Desktop-`PATH` (`~/.local/bin`, `~/.npm-global/bin`, nvm/volta/fnm, Login-Shell-`PATH`, `/usr/local/bin`). Dieselbe Suche nutzen jetzt die CLI-Backends.

## Über CLAUDiA & Update-Prüfung
**Über** oben rechts zeigt Version (`v2.0.2 · Linux`), Lizenz (GPL-3.0, siehe [`LICENSE`](LICENSE)), `Copyleft 🄯 2026 AHGH`, das Repository
<https://github.com/meshchosei/claudia>, die drei gleich breiten Knöpfe **Updates**, **Disclaimer** und **Schließen**.
Beim Start fragt CLAUDiA zusätzlich einmal still (Timeout 4 s, offline ohne Meldung) `releases/latest` auf GitHub ab und zeigt
nur bei einer neueren Version einen ruhigen Hinweis mit Link zum Release über dem Gespräch. Die manuelle Prüfung meldet
„CLAUDiA v2.0.2 ist aktuell“, eine neuere Version mit Direktlink oder offline einen klaren Grund (keine Verbindung,
GitHub-Abfragelimit …). Adresse in `config.properties`: `update_url=https://…` (`update_url=off` schaltet die Prüfung ab).

## Nachrichtenkanäle

Unter **Einstellungen → Nachrichtenkanäle**: **Matrix**, **Telegram**, **ntfy**, **E-Mail** (IMAP/SMTP) und **MeshCore**
(über den MCP-Server von meshchōsei, Antworten höchstens 120 Zeichen). Dazu der **Git-Monitor**: meldet neue Issues,
Kommentare und Pull/Merge Requests auf GitHub, Codeberg/Gitea/Forgejo und GitLab, auf Wunsch an einen anderen Kanal
weitergeleitet, und veröffentlicht nie etwas. Je Kanal eigener Tab, Modell, Arbeitsprofil und
**Token-Sparmodus** (Antworten ohne Werkzeug-Schema). Einzelheiten: Handbuch, Abschnitt 22.

## Datenschutz
**KI-Modelle und Serverstandorte:** Bei Cloud-Modellen verlassen Eingaben – bei aktiver KI-Auto-Antwort auch eingehende
Kanal-Nachrichten, z. B. aus Matrix – deinen Rechner. Die Server stehen je nach Anbieter und Routing überwiegend in den
USA, in China oder in Europa. Nur mit rein lokalen Backends (Ollama, Lemonade; ohne Cloud-Modelle) bleibt die
KI-Verarbeitung vollständig auf deinem System. Gib keine ungeschützten sensiblen, vertraulichen oder personenbezogenen
Daten und keine fremden Chat-Inhalte ohne Einwilligung an Cloud-Modelle und prüfe die Datenschutzbedingungen des Anbieters.

*AI models and server locations:* with cloud models, your input – and, with AI auto-reply on, incoming channel messages
such as from Matrix – leaves your computer. Depending on provider and routing, the servers are mostly in the USA, China or
Europe. Only purely local backends (Ollama, Lemonade; no cloud models) keep AI processing entirely on your system. Do not
send unprotected sensitive, confidential or personal data, or other people's messages without consent, to cloud models,
and check the provider's privacy terms.

Keine Telemetrie, kein CLAUDiA-Server: Chats, Keys, Einstellungen und Klon-Tokens werden lokal gespeichert. Welche Verbindungen
CLAUDiA wann aufbaut (Update-Prüfung bei GitHub, lokale und – nur nach Aktivierung – Online-KI-Anbieter, eigene Klone),
steht in [`DATENSCHUTZ.md`](DATENSCHUTZ.md) bzw. englisch in [`PRIVACY.md`](PRIVACY.md); in der App unter **Über → Datenschutz**.

## Lizenz
CLAUDiA steht unter der **GNU General Public License v3.0 (GPL-3.0)** – siehe [`LICENSE`](LICENSE) (Copyleft 🄯 2026 AHGH).
Wer CLAUDiA oder eine abgewandelte Fassung weitergibt, muss den Quellcode unter derselben Lizenz mitliefern bzw. anbieten.
Versionen bis 0.9.33 wurden unter der MIT-Lizenz veröffentlicht und bleiben unter ihr nutzbar.
Mitgelieferte Komponenten Dritter (Kotlin, Compose Multiplatform, Skiko, kotlinx.coroutines … unter Apache 2.0, Skia unter
BSD-3-Clause, `org.json` gemeinfrei, OpenJDK-Laufzeit unter GPLv2 mit Classpath Exception – Texte in `runtime/legal/`) listet
[`THIRD-PARTY-LICENSES.md`](THIRD-PARTY-LICENSES.md). Beide Dateien liegen in jedem Paket (`/opt/<paket>/`,
`/usr/share/doc/<paket>/`). Die Drittanbieter-Übersicht ist zusätzlich in der App unter
**Über → Drittanbieter** einsehbar.

## Konfig-Editor
Konfigurationsdateien öffnen sich aus der Seitenleiste nicht in kleinen Feldern, sondern als **großer Editor über dem
Gespräch**: Katalog-Quellen und CLI-Backends („Einstellungen → Modelle & Katalog“) sowie das globale und das Projekt-Gedächtnis („Einstellungen → Profile & Sitzungen“,
„Gedächtnis“). Ruhiger Papier- bzw. Dunkel-Hintergrund, Monospace mit Zeilennummern und Bildlaufleisten; in der Kopfzeile
**Rückgängig**, **Wiederholen**, **Kopieren** (Auswahl oder alles), **Einfügen** (System-Zwischenablage), **Abbrechen** und
**Speichern** (prüft die Datei, lädt die Einstellung sofort neu und schließt den Editor). Tasten: `Strg+Z`, `Strg+Y`,
`Strg+S`, `Esc`.

**Prüfen** (ebenfalls in der Kopfzeile): zuerst eine schnelle lokale Prüfung der aktuellen Zeilen – Syntax, Abruf jeder
aktiven Katalog-URL (lesbar? wie viele Anbieter?), CLI-Programme im `PATH`/`~/.local/bin`, fehlende Platzhalter, Grenzen und
mögliche Geheimnisse im Gedächtnis. Danach geht der Text **mit geschwärzten Keys/Tokens** (auch `?key=…` in URLs) samt den
lokalen Befunden an das aktuell gewählte Modell: Ist alles brauchbar, gibt es bessere Flags oder Quellen? Das Ergebnis steht
kompakt unter dem Textfeld (✓ / ! / ✗ mit Zeilennummer, darunter die Einschätzung). Schlägt das Modell eine vollständige
verbesserte Datei vor, übernimmt **Vorschlag übernehmen** sie in den Editor (mit Rückgängig zurück; gespeichert wird erst mit
Speichern). Vorschläge mit geschwärzten Stellen werden nicht angeboten, damit keine Keys verloren gehen.

## Werkzeuge von CLAUDiA
Kleine lokale Modelle (z. B. `qwen2.5-coder:7b` über Ollama) liefern Werkzeugaufrufe oft als Text statt als `tool_calls`.
Steht in der Antwort ein JSON-Objekt `{"name": "<Werkzeug>", "arguments": {…}}` – nackt, als ```` ```json ````-Block oder in
`<tool_call>…</tool_call>` – und ist das Werkzeug bekannt, führt CLAUDiA es wie einen normalen Aufruf aus (mit derselben
Freigabe-Prüfung). Bei der Claude CLI wird der Text nie so ausgewertet.

`list_dir`, `read_file`, `search_files`, `write_file`, `edit_file`, `git_status`, `git_diff`, `git_log`, `run_shell`,
`fetch_url`, `mcp_list_tools`, `mcp_call`, `mcp_add_server`, `mcp_watch`, `analyze`, `job_status`, `job_cancel`,
`delegate_task`, `delegate_result`, `clone_admin`, `schedule_task`, `list_available_models`, `query_model`, `remember_fact`, `forget_fact`,
`search_history`.

- **`fetch_url(url, maxChars?)`** liest öffentliche HTTP/HTTPS-Seiten (Dokus, Links, GitHub – `github.com/…/blob/…` als
  Rohdatei) als reinen Lesetext: Skripte, Styles und Tags werden entfernt, Absätze/Listen/Tabellen bleiben als Zeilen,
  Entities werden dekodiert. Timeout 15 s, höchstens 5 Weiterleitungen, Kürzung an Wortgrenzen (Standard 20 000 Zeichen,
  500–100 000). Lokale und private Ziele sind gesperrt – `localhost`, `127.0.0.0/8`, `10/8`, `172.16/12`, `192.168/16`,
  `169.254/16`, `100.64/10`, `::1`, `fc00::/7`, `fe80::/10` –, auch wenn ein Name dorthin auflöst oder eine Weiterleitung
  dorthin zeigt. Freigabe einmal je Host (für die Aufgabe erteilbar).
- **`list_available_models`** (nur lesend) listet alle in CLAUDiA verfügbaren lokalen und kostenlosen Modelle: ID, Anbieter,
  Zugang (lokal / anonym / Key), Fähigkeiten (`Tools`, `Coding`, `Reasoning`, `Vision`) und Kontext.
- **`query_model(model_id, prompt)`** schickt einen kurzen Prompt direkt an genau dieses Modell – ohne Werkzeug-Schleife,
  ohne Ausweichen, Timeout 15 s – und liefert die Antwort oder den Status (`HTTP 429`, nicht erreichbar, Zeitüberschreitung).
  So kann CLAUDiA freie Modelle nacheinander befragen, vergleichen oder eine zweite Meinung einholen. Erkennbare Geheimnisse
  im Prompt werden vorher geschwärzt; kostenpflichtige Modelle sind ausgeschlossen.

- **`mcp_watch`** beobachtet ein lesendes MCP-Werkzeug über Zeit (z. B. meshchosei → `get_logs`, 15 Min alle 30 s) als
  Hintergrundjob in CLAUDiA, speichert nur neue Einträge als JSONL und meldet sich am Ende automatisch – CLAUDiA wertet dann aus.
- **`analyze`** führt ein Python-Snippet zur Auswertung aus, abgeschottet per bubblewrap: kein Netz, Home/`/run`/`/tmp`
  ausgeblendet, Arbeitsordner nur lesend, beschreibbar nur der Scratch-Ordner. Ohne `bwrap` nur nach Bestätigung.
- **Scratch-Ordner** `~/.cache/claudia/scratch` für Hilfsdateien und Zwischenergebnisse – lesen/schreiben ohne Rückfrage.
- **„Für diese Aufgabe erlauben“** im Freigabe-Dialog: gleichartige Aktionen (dieselben Befehle, dasselbe MCP-Werkzeug,
  derselbe Ordner) laufen bis zum nächsten Prompt ohne weitere Rückfrage. Nie für kritische Aktionen, `sudo`, Shells,
  `rm`, `curl`, Umleitungen in Dateien oder `$(…)`.

| Aktion | Freigabe |
|---|---|
| Lesen im Arbeitsordner und unter `~`, Git lesen, lesende Shell-Befehle (`ls`, `cat`, `grep`, `git status` …), `list_available_models`, `query_model`, `search_history`, `remember_fact`, `forget_fact`, lesende MCP-Werkzeuge | direkt |
| `mcp_watch` auf lesende Werkzeuge, `analyze` in der Sandbox, Dateien im Scratch-Ordner | direkt |
| `fetch_url` (nur öffentliche Adressen) | einmal je Host, für die Aufgabe freigebbar |
| **Automatik an (Standard):** `write_file`/`edit_file` im Arbeitsordner und unter `~`; Shell-Befehle inkl. Verkettungen (`&&`), `git`/`gh`, `rm -rf` im Arbeitsordner, `ssh`/`scp`, `source`, Lesen von Systempfaden (`/usr/lib/jvm`, `/dev/ttyUSB0` …) | direkt |
| Login-/Autostart-Dateien unter `~` (`.bashrc`, `.profile`, `~/.config/autostart`, `~/.local/bin` …) über die Datei-Werkzeuge | Bestätigung |
| `sudo`, `su`, `pkexec`, `doas`; **Schreiben** in Systemordner (`/etc`, `/boot`, `/usr`, `/opt`, `/var`, `/dev` …); `fdisk`, `parted`, `wipefs`, `cryptsetup`; rekursives Löschen außerhalb des Arbeitsordners; Dateien außerhalb von `~` und Arbeitsordner schreiben; schreibende Geräte-MCP-Werkzeuge (`set_…`, `send_…`, `flash_…`, `reboot…`) | Bestätigung bei **jedem** Aufruf (rot) |
| Sensible Pfade (`~/.ssh`, `~/.gnupg`, `.env`, Keystores, Token-Dateien) | Bestätigung (rot markiert) |
| **Automatik aus:** Dateien schreiben/ändern, alle nicht lesenden Shell-Befehle, nicht-lesende MCP-Werkzeuge | Bestätigung mit Vorschau |
| `rm -rf /`, `mkfs`, `dd of=/dev/…`, `curl … \| sh`, `shutdown` … | gesperrt |

Schalter **„Im Nutzerverzeichnis automatisch erlauben“** unter „Einstellungen → Sicherheit“ (Standard an, gespeichert als
`auto_allow_home` in `config.properties`). Ist der Arbeitsordner selbst ein Systemordner, gilt die Automatik dort nicht.

## MCP-Server (eingehend)
CLAUDiA ist selbst ein MCP-Server auf `http://127.0.0.1:47920/mcp` (nur lokal, Bearer-Token, fremde Origins abgewiesen) –
für **jedes** MCP-fähige Programm: Claude Code, Codex, Cursor, eigene Skripte oder andere CLAUDiA-Klone. „Einstellungen → MCP & Vernetzung“ →
„MCP-SERVER (EINGEHEND)“ zeigt URL und Token (je mit Kopier-Knopf) und kopiert eine allgemeine `mcpServers`-JSON-Konfiguration.
Beispiel Claude Code:
```bash
claude mcp add --transport http claudia http://127.0.0.1:47920/mcp --header "Authorization: Bearer <token>"
```
Werkzeuge: `get_claudia_status`, `get_claudia_history` (Geheimnisse geschwärzt), `post_claudia_review` (erscheint in der Karte „Externe Hinweise“
in der Seitenleiste und lässt sich per Klick an CLAUDiA übergeben), `claudia_hello`, `delegate_task`, `delegate_result`,
`claudia_take_mother` (nur Oberflächen) sowie die Admin-Werkzeuge `clone_*` (siehe „Abgesicherter Headless-Klon“).

## Gedächtnis (3 Stufen, token-sparsam)
1. **Kurz-Gedächtnis `memory.md`:** `~/.config/claudia/memory.md` (global) und `<Arbeitsordner>/.claudia/memory.md` (Projekt),
   je höchstens 40 kurze Stichpunkte (älteste fallen weg, Geheimnisse geschwärzt). Beides steht kompakt im System-Prompt.
   CLAUDiA pflegt es selbst mit `remember_fact(scope, fact)` (`project`/`global`) und `forget_fact(query)`.
   Beide Dateien lassen sich über „Einstellungen → Profile & Sitzungen“ im großen Editor bearbeiten (eine Zeile `- Fakt` je Stichpunkt).
2. **Gleitendes Kontextfenster:** An das Modell gehen nur die letzten 8 Nachrichten im Volltext. Der laufende Auftrag bleibt
   vollständig (ältere Werkzeug-Ergebnisse außerhalb des Fensters als Einzeiler, nur die letzten 2 im Volltext, die übrigen
   auf die wichtigsten Zeilen gekürzt); frühere Aufträge werden ohne zusätzlichen LLM-Aufruf zu
   einer Zusammenfassung von höchstens 5 Zeilen verdichtet.
3. **Sitzungsarchiv:** Abgeschlossene Sitzungen („Neu“ bzw. Beenden) landen als JSON-Lines unter
   `~/.local/share/claudia/history/` (0600, Geheimnisse geschwärzt, höchstens 500 Sitzungen). Das lesende Werkzeug
   `search_history(query)` schlägt darin gezielt nach.

## Externe MCP-Server
Alle externen MCP-Server stehen in `~/.config/claudia/config.properties` (`mcp.server.<name>.url=…`, `mcp.server.<name>.token=…`)
und sind gleichwertig: In „Einstellungen → MCP & Vernetzung → MCP-SERVER (EXTERN)“ hat jeder Eintrag **Bearbeiten** und
**Löschen** (nach Bestätigung, dauerhaft). meshchōsei (`127.0.0.1:47913`) wird nur beim allerersten Start einmal als Vorlage
eingetragen (`mcp_defaults_initialized=true`); gelöscht kommt es nie von selbst zurück.

## Klone (Schwestern), LAN & Internet
Verteilte CLAUDiA-Instanzen heißen **Klone** (Schwestern) – gleichwertige CLAUDiAs, die einander Teilaufträge geben.
- **Auf einem Rechner:** Jeder weitere CLAUDiA-Klon nimmt automatisch den nächsten freien Port `127.0.0.1:47920..47929` und trägt
  Port + Token in `~/.config/claudia/instances/` ein (0600, tote Einträge per PID-Prüfung entfernt). Instanzen begrüßen
  sich per MCP-Handshake `claudia_hello` und übergeben einander Teilaufträge mit `delegate_task` / `delegate_result`.
- **LAN-Modus** („Einstellungen → Klone“ → LAN): Der MCP-Server lauscht dann auf allen Schnittstellen (`0.0.0.0`),
  sonst nur auf `127.0.0.1`. Zugriff immer nur mit Bearer-Token; nach 20 falschen Tokens in 10 Minuten wird ein Absender
  vorübergehend abgewiesen.
- **UDP-LAN-Discovery** auf Port `47930`: Instanzen im LAN-Modus kündigen sich alle 10 s per Broadcast an – nur
  Instanz-ID, Hostname, MCP-Port, Modell und Status (`ready`/`busy`), **nie** ein Token oder Secret.
- **Team-Secret** (gleiches Passwort auf allen Rechnern, mind. 8 Zeichen): Daraus wird per HMAC-SHA256 ein Team-Token
  abgeleitet, das alle Team-Mitglieder akzeptieren; jede Ankündigung trägt einen HMAC-Nachweis. Gleiches Team → automatische
  Kopplung. Ohne Team-Secret erscheint eine gefundene Instanz mit einem Feld für ihren Token (einmalig, wird gespeichert).
- **Remote-Klon (IP : Port) hinzufügen:** exakte IP-Adresse/Domain, Port und Bearer-Token; „Testen“ prüft per
  `claudia_hello`, gespeichert in `~/.config/claudia/remotes.json` (0600) und danach für `delegate_task` nutzbar.
  Statt Host geht auch eine `https://…`-Adresse (z. B. hinter einem TLS-Proxy).
- **Headless-Klon** (`claudia --headless [--port <n>] [--name <name>] [--local]`): CLAUDiA ohne Fenster als schlanker
  Hintergrund-Klon – MCP-Server, LAN-Discovery (Standard: im LAN erreichbar; `--local` = nur `127.0.0.1`), LLM-Pool und
  `delegate_task`; ideal für Linux-Mini-Server. `--name` wird zur Klon-ID. Das Token steht in `~/.config/claudia/config.properties`
  (`mcp_token`) und wird nie ausgegeben; mit gleichem Team-Secret koppeln Klone automatisch. Da niemand am Gerät freigeben kann,
  lehnt ein Headless-Klon alle Aktionen mit Freigabepflicht (Schreiben, kritische Befehle) ab – Lesen, Recherche und LLM-Arbeit laufen.
- **Achtung:** Die Verbindung ist einfaches HTTP. Tokens gehen im LAN unverschlüsselt über das Netz; über das Internet nur
  per VPN/SSH-Tunnel oder hinter einem TLS-Proxy (`https://`) koppeln, nie den Port ungeschützt freigeben.

## Mutter & Schwestern (eine Admin-Instanz)

- **Genau eine Mutter:** Die erste gestartete CLAUDiA-Oberfläche hält `~/.local/state/claudia/mother.lock` und ist die **Mutter** (Admin). Jede weitere Oberfläche startet automatisch als **Schwester** (ohne Admin-Rechte), Headless-Instanzen sind **Klone**. Im LAN-Team kündigt jede Instanz ihre Rolle an (`role=mother/sister/clone`, per Team-Secret signiert); sieht eine Mutter eine ältere Team-Mutter, wird sie Schwester.
- **Sauberes Beenden:** Beim Schließen werden Sperre, Instanz-Eintrag und LAN-Eintrag sofort entfernt (Abmeldung `role=gone`) – die beendete Instanz taucht beim Neustart nicht als „Geist-Klon“ auf. Auch nach einem Absturz gibt das Betriebssystem die Sperre frei.
- **Übergabe beim Schließen der Mutter:** Laufen weitere Oberflächen, zeigt CLAUDiA den Dialog **MUTTER-ROLLE ÜBERTRAGEN**: Schwester auswählen und **Übertragen & beenden** (sie übernimmt sofort), **Ohne Übergabe beenden** (die nächste gestartete Instanz wird Mutter) oder **Abbrechen**. Eine Schwester kann die Rolle auch selbst übernehmen, wenn gerade keine Mutter aktiv ist.
- **Admin-Rechte nur für die Mutter:** Klone bauen, eintragen, bearbeiten, löschen, administrieren (Dienste, Dateien, Befehle, Modelle) und Rollen vergeben. Schwestern zeigen „Nur die aktive Mutter-Instanz hat Admin-Rechte“ und wer gerade Mutter ist.

## Abgesicherter Headless-Klon (Mietserver / SSH-Tunnel)

> **1-Klon-pro-System-Regel:** Auf jedem Zielsystem läuft nur ein Klon-Dienst. Beim Installieren eines neuen Klon-Pakets wird ein vorhandener Klon-Dienst gestoppt, bevor die neue Instanz startet. Für parallele Instanzen auf einem Rechner bitte die Vollversion verwenden.

Unter **Einstellungen → 3 Klone → „Abgesicherten Headless-Klon bauen“** (oder `./build-secure-clone.sh`) entsteht aus den Quellen ein Paket mit **eincompiliertem 256-Bit-Schlüssel**:

- MCP nimmt **ausschließlich** diesen Schlüssel an (kein eigenes Zufalls-Token, kein Team-Token); falscher Schlüssel → `401`.
- Keine LAN-Discovery (keine UDP-Broadcasts im Rechenzentrum), Bindung nur an `127.0.0.1` – Zugriff per `ssh -L`; alle Schnittstellen nur mit `--bind-all`.
- Optionales Zeitlimit (*Unbegrenzt / 1 Stunde / 24 Stunden / 7 Tage / 30 Tage*): danach jede Anfrage `403 {"error":"expired"}`, der Klon beendet sich sauber (auch ohne Anfrage, pünktlich zum Ablauf).
- Startet immer ohne Fenster; im Terminal (auch bei `--help`) nur `CLAUDiA 2.0.2`.

CLAUDiA speichert Schlüssel und Ablauf in `secure_clones.json` (Rechte 0600) und trägt den Klon als Remote-Klon über den Tunnel ein (`http://127.0.0.1:47950/mcp`, weitere Klone 47951 …). Die Karte zeigt Tunnel- und Startbefehl zum Kopieren:

```bash
# auf dem Server
tar xzf claudia-clone-hetzner-1.tar.gz && ./claudia-clone-hetzner-1/start.sh      # Hintergrund; beenden: ./claudia-clone-hetzner-1/stop.sh
# oder dauerhaft als Dienst – löst alte Klon-Dienste ab, startet, prüft und gibt den fertigen Tunnel-Befehl aus
sudo ./claudia-clone-hetzner-1/install-service.sh --port 47920 --local-port 47950 --tunnel-target root@server
# auf diesem Rechner (ohne bekanntes Ziel mit Platzhaltern; install-service.sh nennt den fertigen Befehl)
ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>
```

- **Hintergrund:** `--daemon` startet den Klon per `setsid`/`nohup` im Hintergrund und kehrt sofort zurück (still: nur `CLAUDiA 2.0.2`). `--port <n>` ist der Wunsch-Port: belegt → automatisch der nächste freie (bis +19); nur mit `--strict-port` bricht der Start bei belegtem Port mit Exit-Code 1 ab. Jedes `.tar.gz` enthält `start.sh` (Hintergrund mit `--daemon` auf dem Bau-Port, weitere Optionen werden durchgereicht) und `stop.sh` (beendet den aus diesem Ordner gestarteten Klon).
- **Vollautomatische Installation (neu in 0.9.18):** `install-service.sh` sucht **alle** `claudia-clone-*.service` (v01, v02, v03 …), löst jede andere Instanz mit `systemctl disable --now` ab (Port 47920 wird frei), startet den eigenen Dienst gleich selbst (`systemctl daemon-reload && systemctl enable --now claudia-clone-<name>`; nur vorbereiten: `--no-start`) und prüft ihn per Health-Check (`systemctl is-active` + lauschender Port, Ausweich-Port wird erkannt, Wartezeit `--wait <s>`, Standard 60). Erst dann folgen `STATUS: active`, `PORT:`, `TOKEN:` und `TUNNEL:` – mit `--tunnel-target <nutzer@host>`, `--local-port <port>` (und optional `--ssh-port <n>`) als sofort ausführbarer `ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L <lokal>:127.0.0.1:<remote> <nutzer@host>` ohne Platzhalter; ohne `--tunnel-target` nimmt das Skript den aufrufenden Nutzer und FQDN bzw. die erste IP des Servers (nie eine Container-ID). Kommt der Dienst nicht hoch: `STATUS: failed`, die letzten `journalctl`-Zeilen und Exit-Code 1. `start.sh` startet einen installierten, aber gestoppten Dienst über systemd statt einen zweiten Klon daneben; `stop.sh` stoppt den Dienst auch ohne root (per `sudo -n`).
- **Direkt-Upload per SSH (überarbeitet in 0.9.16 und 0.9.18):** Beim Bauen mit Ziel „Server“ optional *SSH-Ziel* (`root@server` oder `root@server:2222`), *SSH-Port* und *SSH-Schlüssel* (`~/.ssh/id_ed25519`) angeben. CLAUDiA legt per `ssh` den Zielordner `~/claudia-clones` an (`mkdir -p`), lädt das Paket per `scp` hoch, ruft `install-service.sh --local-port <lokal> --tunnel-target <ziel>` auf (startet und prüft den Dienst; übernimmt einen Ausweich-Port aus `PORT:` für den Tunnel), öffnet den Tunnel und prüft sofort, ob der lokale Tunnel-Port (47950, 47951 …) erreichbar ist – alles mit `-o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=10`. Schlägt ein Schritt fehl, nennt die Meldung Schritt, Exit-Code, die letzte ssh/scp-Zeile und einen Klartext-Hinweis (z. B. „Anmeldung abgelehnt – SSH-Schlüssel … einrichten“ oder „sudo verlangt ein Passwort“).
- **Home des Dienstes (neu in 0.9.31):** Der Benutzer `claudia-clone` hat jetzt `/var/lib/claudia-clone-<name>` als Home (statt `/nonexistent`), die Unit setzt zusätzlich `HOME` und `-Duser.home`. Damit klappt `schedule_task` auf System-Klonen. Bestehende Klone neu bauen und erneut installieren.
- **Aufräumen (neu in 0.9.31):** Jedes `.tar.gz` enthält `uninstall-service.sh` (`sudo /opt/claudia-clone-<name>/uninstall-service.sh`; `--purge` löscht auch die Daten, `--clean-old` entfernt nur die Reste anderer Klone). `install-service.sh --clean-old` bzw. das Häkchen beim Direkt-Upload löscht alte Unit-Dateien und Programmordner, sobald der neue Dienst läuft. Wird ein Klon in CLAUDiA gelöscht, endet auch sein lokaler SSH-Tunnel.
- **Tunnel bleibt stabil:** Der kopierbare Tunnel-Befehl enthält `-o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes` – stille Tunnel werden nicht mehr getrennt, tote erkannt, ein belegter lokaler Port meldet sofort einen Fehler.
- **systemd:** Jedes Klon-Paket enthält `claudia-clone-<name>.service` und `install-service.sh`. `.tar.gz`: `sudo ./claudia-clone-<name>/install-service.sh [--port n] [--local-port n] [--tunnel-target nutzer@host] [--no-start]` (stoppt und deaktiviert vorher alle anderen `claudia-clone-*.service` sowie von Hand gestartete Klone, legt den Nutzer `claudia-clone` an, kopiert nach `/opt/claudia-clone-<name>`, nur root/claudia-clone dürfen lesen, startet den Dienst mit `enable --now`, prüft ihn und gibt am Ende `STATUS:`, `PORT:`, `TOKEN:` und `TUNNEL:` aus). `.deb`: Unit liegt unter `/lib/systemd/system/` und ist installiert, aber nicht gestartet – `systemctl enable --now claudia-clone-<name>` genügt.
- **Eine Klon-Karte:** „3 Klone → CLAUDiA-KLONE“ zeigt alle Klone in einer Liste (`Abgesichert · Restzeit …` / `LAN` / `Remote` / `lokal`), jede Zeile mit gut treffbaren Buttons: **Prüfen** (Verbindung/Status sofort testen), **Bearbeiten** (IP/Host und Port), **Admin** (Tunnel-, Start- und Dienst-Befehl, „Token kopieren“, Status/Befehl/Beenden) und – abgesetzt rechts in Rot – **Löschen**, erst nach Bestätigung („Klon ‚…‘ wirklich löschen? (Schlüssel und Eintrag werden entfernt)“); gelöscht wird überall (Liste, Remote-Eintrag, `secure_clones.json`). Darunter aufklappbar „+ Remote-Klon hinzufügen“ und „+ Abgesicherten Headless-Klon bauen“ – dort mit Ziel **Server (SSH-Tunnel 47950+)** oder **Lokal (direkt 47930+)**: ein lokaler Test-Klon wird gleich als `127.0.0.1:47930` (nächster freier Port) eingetragen und ist nach dem Start (`start.sh`) sofort verbunden.
- **Ports & Wiederfinden:** Mutter und weitere Oberflächen nutzen **47920..47929**, lokal gebaute abgesicherte Klone **ab 47930** – ein lokaler Klon kollidiert so nie mit einer Mutter. Ist ein Port belegt, weicht jede Instanz automatisch auf den nächsten freien aus (auch mit `--port`/`--daemon`; nur `--strict-port` bricht ab). Beim Start der Mutter und bei jedem **Prüfen** pingt sie alle eingetragenen Klone im Hintergrund an; antwortet ein lokaler Klon (`127.0.0.1`) auf seinem Port nicht (oder liegt dort die Mutter selbst), sucht sie **47920..47949** mit seinem Bearer-Token ab, trägt den gefundenen Port in `remotes.json` und `secure_clones.json` ein und verbindet sofort. Diese markierten Proben zählen bei anderen Instanzen nicht als Fehlversuch (keine Aussperrung).
- **Paket & Befehle:** Unter jedem gebauten abgesicherten Klon stehen (aufklappbar) Paketpfad(e) `~/claudia-clones/claudia-clone-<name>.tar.gz` (und `.deb`), Start (lokal `~/claudia-clones/claudia-clone-<name>/start.sh`, Server `tar xzf … && ./claudia-clone-<name>/start.sh`), Stopp (`stop.sh`), SSH-Tunnel (nur Server), systemd-Dienst und „Token kopieren“ – jeweils mit Kopier-Button.
- **Verbinden:** Abgesicherte Klone grüßen niemanden (kein `claudia_hello`, Tarnkappe). CLAUDiA verbindet sie – und manuelle Remote-Klone, die nicht grüßen – direkt per `POST /mcp` mit `Authorization: Bearer <schlüssel>` (`tools/list`, dann `clone_status`): HTTP 200 → verbunden (grün, auch im Cockpit), nutzbar für `delegate_task` und die Admin-Werkzeuge.
- **Fern-Administration:** „Admin“ öffnet ein großes Admin-Overlay mit vier Tabs: **1 System & Ressourcen** (Hostname, OS/Kernel, Uptime, CPU-Last, RAM und Festplatte mit Balken, lauschende Ports aus `ss -tlnp`, live alle 5 s), **2 Dienste & Prozesse** (wichtige oder alle systemd-Dienste mit Status und **Start / Stopp / Neustart** nach Bestätigung, Top-Prozesse nach CPU und RAM), **3 Logs & Remote-Dateien** (`journalctl` je Dienst/Priorität/Filter oder Ende einer Log-Datei; Text-/Konfigurationsdateien vom Server im großen Editor-Layer öffnen und atomar zurückspeichern – abgelehnt, falls sie inzwischen geändert wurden), **4 Klon-Steuerung** (Port, Arbeitsordner, Restlaufzeit, Zugang & Token, Arbeitsordner wechseln, Klon neu starten, **sofort widerrufen & beenden** – optional mit Löschen von Schlüssel und Eintrag –, Experten-Terminal für Einzelbefehle).
- **Anbieter-Keys & Modelle auf dem Klon:** Tab 4 zeigt den Status aller Anbieter direkt vom Klon (`clone_get_provider_status`:
  „✓ gesetzt (Herkunft)“ / „—“, Modellzahl) mit Eintragen/Ändern/Löschen per Klick und **„Klon-Modelle neu laden“**
  (`clone_refresh_models`); es sendet einen Key (Hugging Face, OpenRouter, Groq, Mistral, eigener Endpunkt)
  direkt an den Klon oder löscht ihn dort (`clone_set_provider_key` / `clone_delete_provider_key`); der Klon lädt seine Modelle
  sofort neu. Solange das Overlay offen ist, wählt die Hauptauswahl oben das LLM des Klons; was dort nicht wählbar ist,
  steht gedimmt in der Liste und lässt sich mit dem Augen-Symbol neben dem Suchfeld oder **`Alt+W`** ausblenden. Bei `HTTP 429` weicht ein Headless-Klon selbst auf die nächsten freien
  Modelle aus (auch lokale). Tab 1 zeigt die echte Container-CPU (cgroup bzw. `ps`), wichtig in Proxmox-LXC.
- **MCP-Werkzeuge jedes Klons:** `clone_status` (inkl. Ports), `clone_exec`, `clone_shutdown`, `clone_services` (list/start/stop/restart; ohne Rechte zweiter Versuch mit `sudo -n`), `clone_logs`, `clone_read_file`, `clone_write_file` (≤ 1 MB, atomar, Rechte bleiben, `expected_modified_ms` gegen Überschreiben), `clone_control` (set_workspace, restart – unter systemd per Exit 75), `clone_get_models` / `clone_set_model` (aktives LLM sehen und live umschalten – im Admin-Overlay Tab 4 angezeigt, gewählt über die Hauptauswahl oben). Kennt ein älterer Klon-Build ein Werkzeug noch nicht, zeigt das Overlay „Dieser Klon nutzt eine ältere Build-Version – bitte Klon neu bauen/aktualisieren“. Abgesicherte Klone führen sie mit gültigem Schlüssel direkt aus; eine normale CLAUDiA fragt vorher ihren Menschen (headless ohne Mensch: abgelehnt). Für das LLM: `clone_admin` (Befehle und Beenden nur nach Freigabe). Hinweis: Dienste starten/stoppen und Systemdateien schreiben braucht auf dem Server die nötigen Rechte – der Dienst-Nutzer `claudia-clone` hat sie nicht ohne passende sudoers-Regel.
- **amd64:** `.tar.gz` mit gebündelter Java-Laufzeit (eigene jlink-Laufzeit mit `bin/java`; passt sie nicht zur glibc des Servers, nimmt das Startskript das System-Java ≥ 17); optional zusätzlich `.deb` (`claudia-clone-<name>`, nur `libc6` als Abhängigkeit).
- **Ältere Server:** Die amd64-Laufzeit stammt wie bei den Release-Paketen aus dem portablen Temurin 21 unter `~/.cache/claudia-build/` (fehlt es, wird es einmalig geladen, auch ohne `--online`); ein selbst gesetztes `claudia.jdk` geht vor. Verlangt die Laufzeit mehr als glibc 2.31, bricht der Bau ab (`objdump` aus `binutils` nötig).
- **arm64:** `.tar.gz` ohne Laufzeit – auf dem Server `openjdk-17-jre-headless` (oder neuer) installieren.
- Ablage: `~/claudia-clones/`. Gebaut wird in einer temporären Arbeitskopie; der Schlüssel landet nie im `build/` der Quellen und wird nur über die Umgebung übergeben.
- Quellen: `~/claudia` bzw. `clone_source_dir` in `config.properties`.

Von Hand: `CLONE_SECRET=<64 hex> ./build-secure-clone.sh --name hetzner-1 --expires 7d --arch amd64 [--deb]` (ohne `CLONE_SECRET` wird ein Schlüssel erzeugt und einmal ausgegeben). Direkt mit Gradle: `-PcloneName=… -PcloneSecret=… -PcloneExpiresAt=<epochMillis> -PcloneStealth=true cloneDist` – ohne diese Properties ist `EmbeddedSecurity` leer und CLAUDiA verhält sich normal.

## Sprache
Deutsch und Englisch, umschaltbar über die beiden Flaggen unten in der rechten Leiste (neben System / Hell / Dunkel).
Beim allerersten Start gilt die Systemsprache (`de` → Deutsch, sonst Englisch); jede Wahl wird gespeichert (`language`).

## Bauen
**Voraussetzung: JDK 17–21** (z. B. `sudo apt install openjdk-21-jdk`). Gradle 8.7 läuft nicht auf neueren JDKs wie 25 –
`./gradlew` und `./build-release.sh` wählen deshalb automatisch ein passendes JDK: zuerst `JAVA_HOME` bzw. `java` im PATH,
wenn es Version 17–21 ist, sonst bekannte Installationsorte von JDK 21 und 17 (`/usr/lib/jvm/java-21-openjdk-amd64`,
Temurin, Homebrew, macOS, SDKMAN; siehe `gradle/find-jdk.sh`). Ein manuelles `JAVA_HOME` ist nur nötig, wenn das JDK woanders liegt.
```bash
./gradlew test          # Unit-Tests
./gradlew run           # starten
./gradlew packageDeb    # build/compose/binaries/main/deb/claudia_0.9_amd64.deb
./build-release.sh      # alle Tests + alle Release-Pakete nach build/release/
```
`HANDBUCH.md` wird beim Bauen in die App eingebettet (Hilfe → Handbuch).
