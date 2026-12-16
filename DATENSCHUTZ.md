# Datenschutz

CLAUDiA ist eine Desktop-Anwendung, die auf deinem eigenen Rechner läuft. Es gibt **keinen CLAUDiA-Server**, kein
Konto und **keine Telemetrie**: CLAUDiA sendet keine Nutzungs-, Absturz- oder Analysedaten an den Entwickler
(`meshchosei`) oder an Dritte.

## KI-Modelle: Serverstandorte und Datenverarbeitung

Bei einem Cloud-Modell verlassen deine Eingaben den eigenen Rechner und gehen an externe Server – mitsamt allem, was
CLAUDiA für die Aufgabe mitschickt. Ist die **KI-Auto-Antwort** eines Kanals (z. B. Matrix) an, gilt das auch für
eingehende Nachrichten.

Wo diese Server stehen, hängt vom Anbieter und vom Routing ab – überwiegend in den **USA**, in **China** oder in
**Europa**:

- **USA:** z. B. Anthropic (Claude), OpenAI
- **China:** z. B. DeepSeek, Qwen (beim Hersteller selbst)
- **Europa:** z. B. Mistral
- **Je nach Routing:** OpenRouter, FreeLLMAPI und andere Vermittler reichen Anfragen an wechselnde Anbieter weiter. Auch ein
  lokal laufendes FreeLLMAPI-Gateway schickt sie in die Cloud.

Entscheidend ist, wer das Modell betreibt, nicht wer es entwickelt hat.

**Vollständig auf dem eigenen System** bleibt die KI-Verarbeitung nur mit rein lokalen Backends wie **Ollama** oder
**Lemonade** auf diesem Rechner. Ausnahme: Cloud-Modelle, die über Ollama angebunden sind, rechnen auf fremden Servern.

Bei externen Modellen deshalb:

- Keine ungeschützten sensiblen, vertraulichen oder personenbezogenen Daten übertragen.
- Keine fremden Chat-Inhalte ohne Einwilligung weitergeben.
- Die Datenschutzbedingungen des gewählten Anbieters prüfen.

## Was lokal gespeichert wird

Alles bleibt auf deinem Rechner, in deinem Benutzerverzeichnis (Konfiguration und Klon-Schlüssel mit Rechten nur für dich):

| Ort | Inhalt |
|---|---|
| `~/.config/claudia/` | Einstellungen (`config.properties`), API-Keys, MCP-Token, Team-Secret, Remote-/Klon-Einträge und Klon-Schlüssel, globales Gedächtnis (`memory.md`), eigene `/befehle`, Modell-Katalog und -Erreichbarkeit |
| `~/.local/share/claudia/history/` | Sitzungsarchiv deiner Gespräche (für `search_history`, höchstens 500 Sitzungen) |
| `<Arbeitsordner>/.claudia/` | Projekt-Gedächtnis und Projekt-`/befehle` |
| `/var/lib/claudia-headless/` | dasselbe für den Headless-Dienst (`claudia-headless`) |

Du kannst diese Ordner jederzeit ansehen, sichern oder löschen.

## Welche Verbindungen CLAUDiA aufbaut

| Verbindung | Wann | Was übertragen wird |
|---|---|---|
| **Update-Prüfung** `api.github.com/repos/meshchosei/claudia/releases/latest` | einmal beim Start und auf Knopfdruck („Jetzt nach Updates suchen“) | eine einfache Abfrage der neuesten Version (User-Agent `CLAUDiA-update-check`). GitHub sieht dabei – wie bei jedem Web-Aufruf – deine IP-Adresse. Abschalten: `update_url=off` in `config.properties` |
| **Lokale LLMs** (Ollama, LM Studio, `llama.cpp`, lokale OpenAI-kompatible Server) | immer, nur `127.0.0.1` bzw. die von dir eingetragene Adresse | Prompts bleiben auf deinem Rechner bzw. in deinem Netz |
| **Lokale CLIs** (z. B. eingetragene Kommandozeilen-Werkzeuge) | wenn du ein CLI-Modell wählst | das CLI-Programm entscheidet selbst, wohin es Daten schickt – bei Cloud-CLIs geht der Prompt an deren Anbieter |
| **Online-KI-Anbieter** (OpenRouter, Groq, Hugging Face, Mistral, Google, NVIDIA, Cerebras, Cohere, OVHcloud, llm7 u. a.) | nur wenn du einen **eigenen Key einträgst** oder **„Freie Online-Quellen nutzen“ / das Starter-Setup** aktivierst | Modelllisten werden abgefragt; **Prompts** gehen nur an das gerade aktive Online-Modell (siehe unten) |
| **Free-LLM-Katalog** (`raw.githubusercontent.com`: `open-free-llm-api/awesome-freellm-apis`, `mnfst/awesome-free-llm-apis`) | nur bei aktivierten freien Online-Quellen | reine Abfrage öffentlicher Listen |
| **Standard-Anbieter** (`raw.githubusercontent.com/meshchosei/claudia/main/providers.json`) | beim Katalog-Refresh (nur bei aktivierten freien Online-Quellen) und auf Knopfdruck „Quellen von GitHub nachladen“ | reine Abfrage einer öffentlichen Datei; es werden keine Keys oder Einstellungen gesendet. Abschalten: `providers_url=off` in `config.properties` |
| **Eigene Klone** (LAN, SSH-Tunnel, Remote) | wenn du sie einträgst oder verbindest | Aufträge und Admin-Aufrufe direkt zwischen deinen Geräten |
| **LAN-Ankündigung** (UDP-Broadcast, Port 47930) | nur im LAN-Modus („Im LAN erreichbar“) bzw. beim Headless-Dienst | Instanz-Kennung, Rechnername, Port, Name des aktiven Modells und Status – nur im eigenen Netz |
| **`fetch_url`** | wenn CLAUDiA eine Web-Seite abrufen soll und du das freigibst | eine normale HTTP-Abfrage der Seite |
| **Externe MCP-Server** | nur die, die du selbst einträgst | was der jeweilige Server verlangt |
| **Matrix-Kanal** (dein Homeserver) | nur wenn du ihn unter „Nachrichtenkanäle“ aktivierst oder dort testest | Access Token, Abruf neuer Nachrichten aus dem eingestellten Raum, Test-, Antwort- und deine im Tab „Matrix“ geschriebenen Nachrichten. Antworten können Inhalte aus Dateien und Befehlsausgaben enthalten; der Raum ist unverschlüsselt, der Betreiber des Homeservers kann mitlesen |
| **Telegram-Kanal** (`api.telegram.org`) | nur wenn du ihn aktivierst oder testest | Bot-Token, Abruf neuer Nachrichten an den Bot, Antworten und deine im Tab „Telegram“ geschriebenen Nachrichten. Bot-Chats sind nicht Ende-zu-Ende-verschlüsselt |
| **ntfy-Kanal** (ntfy.sh oder dein Server) | nur wenn du ihn aktivierst oder testest | Zugang, Thema, Antworten und deine Nachrichten; wer das Thema kennt und Zugriff hat, kann mitlesen |
| **E-Mail-Kanal** (dein IMAP-/SMTP-Anbieter) | nur wenn du ihn aktivierst oder testest | Anmeldung, Abruf neuer Post im eingestellten Ordner, Versand der Antworten |
| **MeshCore-Kanal** (dein meshchōsei) | nur wenn du ihn aktivierst oder testest | Abruf und Versand über den MCP-Server; die Nachrichten gehen anschließend per Funk und können mitgehört werden |
| **Git-Monitor** (GitHub, Codeberg, GitLab oder dein Server) | nur wenn du ihn aktivierst oder testest | regelmäßige Leseanfragen zu den eingetragenen Repositories, dazu der API-Token des jeweiligen Servers, falls eingetragen. Mit Weiterleitung gehen Meldungen samt Text auch an den gewählten Kanal, mit KI-Auto-Antwort an das Modell |

**Frische Installation:** CLAUDiA startet „nackt“ – es nutzt nur lokale LLMs und Anbieter, für die du in CLAUDiA selbst
einen Key einträgst. Keys aus Umgebungsvariablen oder Shell-Dateien (z. B. `~/.bashrc`) und anonyme Online-Anbieter
werden erst verwendet, wenn du das Starter-Setup oder „Freie Online-Quellen nutzen“ einschaltest.

## Was Online-Anbieter sehen

Sobald ein Online-Modell aktiv ist, erhält dessen Anbieter deine Prompts **und alles, was CLAUDiA für die Aufgabe
mitschickt**: Gesprächsverlauf, Gedächtnis-Fakten, Dateiinhalte und Befehlsausgaben, die die Werkzeuge gelesen haben.
Für diese Daten gelten die Bedingungen des jeweiligen Anbieters – kostenlose Angebote nutzen Eingaben teils zum Training.

Gut zu wissen:

- Ist **kein lokales Modell** verfügbar, aber ein Online-Anbieter aktiv, wählt CLAUDiA beim Start automatisch ein
  Online-Modell vor (lokale Modelle haben immer Vorrang). Das aktive Modell steht oben in der Kopfleiste.
- Liefert ein **kostenloses** Online-Modell ein Rate-Limit (HTTP 429), weicht CLAUDiA auf ein anderes kostenloses
  Online-Modell aus – auch bei einem anderen Anbieter – und vermerkt das im Verlauf. Lokale und kostenpflichtige Modelle
  weichen nie aus.
- Wer Prompts sicher im eigenen Netz halten will, nutzt nur lokale Modelle bzw. eigene Klone und lässt die freien
  Online-Quellen aus.

## Sicherheitshinweise

- Der eingebaute MCP-Server lauscht standardmäßig nur auf `127.0.0.1` und verlangt ein Bearer-Token. Im LAN-Modus bzw.
  mit `--no-auth` (Headless-Paket ab Werk) können Geräte deines privaten Netzes zugreifen – siehe Handbuch.
- Klone geben gesetzte Anbieter-Keys nie an die Mutter zurück; im Status steht nur „gesetzt“.
- Keys, Tokens, Passwörter und private Schlüssel werden in Verlauf, Sitzungsarchiv und Shell-Ausgaben geschwärzt, bevor
  sie gespeichert oder an ein Modell geschickt werden. Shell-Befehle, die Schlüssel-/Token-Dateien (`~/.ssh`, `.env`,
  `config.properties`, `keys.json` …) lesen, brauchen immer deine ausdrückliche Freigabe.
- `config.properties` mit deinen Keys wird direkt mit Rechten nur für dich (0600) angelegt.
- `fetch_url` ruft nur öffentliche Adressen ab – lokale, private und Cloud-Metadaten-Adressen (z. B. `169.254.169.254`,
  auch über IPv6-Umwege) sind gesperrt.

## Kontakt

Fragen und Hinweise: https://github.com/meshchosei/claudia (Issues).
