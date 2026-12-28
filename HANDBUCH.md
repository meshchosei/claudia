# CLAUDiA – Handbuch

Version 2.0.2 · persönliche KI-Coding- & System-Schwester für den Linux-Desktop (Kotlin + Compose for Desktop) mit
bidirektionalem MCP.

Dieses Handbuch beschreibt alle Funktionen, Befehle und Einstellungen. Es ist auch in der App eingebaut:
**„?“** oben rechts oder **F1** → Abschnitt **Handbuch** (mit Suche).

## Inhalt

1. Begriffe
2. Installation, Start und Deinstallation
3. Kommandozeile
4. Die Oberfläche
5. Tastenkürzel
6. Zeitplan (Automationen)
7. Eigene /slash-Befehle
8. Eingebaute Hilfe
9. Modelle und Kataloge
10. Werkzeuge der Schwester
11. Web-Abruf mit fetch_url
12. Gedächtnis (memory.md, Kontext, Archiv)
13. Sicherheit und Freigaben
14. MCP – eingehend und extern
15. Mutter, Schwestern und Klone
16. Abgesicherte Headless-Klone (Mietserver, SSH-Tunnel, systemd)
17. Headless-Paket für das LAN (ohne Schlüssel-Zwang)
18. Setup umziehen, Update-Hinweis, Sprache und Design
19. Dateien und Orte
20. Fehlerbehebung
21. Bauen aus den Quellen
22. Nachrichtenkanäle

---

## 1. Begriffe

| Begriff | Bedeutung |
|---|---|
| **Schwester** | CLAUDiA selbst – die KI, mit der du im Gespräch arbeitest. Sie nutzt Werkzeuge auf deinem Rechner. |
| **Mutter** | Die eine CLAUDiA-Oberfläche je Rechner mit Admin-Rechten (Klone bauen, verwalten, administrieren). |
| **Schwester-Instanz** | Jede weitere Oberfläche auf demselben Rechner – voll nutzbar, aber ohne Admin-Rechte. |
| **Klon** | CLAUDiA ohne Fenster (`--headless`), z. B. auf einem Mini-Server im LAN. |
| **Abgesicherter Klon** | Headless-Klon mit eincompiliertem 256-Bit-Schlüssel, optionalem Zeitlimit, nur `127.0.0.1` (für SSH-Tunnel). |
| **Arbeitsordner** | Der Projektordner, in dem die Schwester liest, schreibt und Befehle ausführt. |
| **MCP** | Model Context Protocol – CLAUDiA ist MCP-Server (eingehend) und ruft andere MCP-Server auf (extern). |

## 2. Installation, Start und Deinstallation

### Installation

```bash
su -
dpkg -i claudia_0.9_amd64.deb      # installiert nach /opt/claudia/
exit
```

### Start und Deinstallation

- **Starten:** über das Startmenü (**Entwicklung → CLAUDiA**) oder im Terminal mit `claudia` (Symlinks `/usr/local/bin/claudia`, `/usr/bin/claudia`).
- **Arbeitsordner:** Im Terminal in einem Projektordner gestartet, wird dieser zum Arbeitsordner (außer `/` und `~`).
- **Java und System:** Das Paket bringt seine Java-Laufzeit mit; es läuft ab Linux Mint 20 / Ubuntu 20.04 / Debian 11 (`libc6 >= 2.31`).
- **Selbsttest** der gebündelten Module: `/opt/claudia/bin/claudia --selftest` (Exit-Code 0 = alles da).
- **Deinstallation** als root: `dpkg -r claudia`. Einstellungen in `~/.config/claudia/` bleiben erhalten.

### Der allererste Start

Beim allerersten Start erscheint ein eigenes Hinweis-Fenster (Signet, `CLAUDiA v2.0.2`, Banner, Disclaimer). CLAUDiA kann
Shell-Befehle ausführen, Dateien ändern und sich mit Klonen und KI-APIs verbinden. Also:

- **Backups** anlegen.
- **Kritische Befehle** prüfen.
- **Klon-Pakete und Schlüssel** nie weitergeben.
- **Nutzungsbedingungen** der KI-Anbieter beachten.

Erst **„Verstanden & starten“** schließt den Start ab (`disclaimer_accepted_version`). Wieder einsehbar ist der Hinweis
über **Über** → **Disclaimer**.

### Nackter Erststart

Eine frische Installation lädt zunächst **nur lokale LLMs** (Ollama, LM Studio, llama.cpp auf `127.0.0.1:8080`, lokale
CLI-Backends) und Anbieter, für die du selbst einen Key hinterlegt hast. Anonyme Online-Anbieter (LLM7, OVHcloud,
Kilo Code …) und der Live-Katalog werden gar nicht erst angefragt (`online_sources=off`).

**Online-Quellen einschalten** – einer dieser Wege:

- **„Freie Quellen & Starter-Setup laden“**
- **Einstellungen → Modelle & Katalog** → „Freie Online-Quellen nutzen“
- **Anonymen Anbieter** gezielt aktivieren

Im nackten Zustand werden auch **Keys aus Umgebung und Shell-Dateien** (`~/.bashrc`, `~/.profile`, z. B. `HF_TOKEN`)
nicht gelesen – nur Keys, die du in CLAUDiA selbst einträgst.

Der Einrichtungs-Dialog erscheint beim frischen Erststart immer. Er ist jederzeit über
*Einstellungen → Modelle & Katalog* → „⚙ Einrichten – Starter-Setup …“ erreichbar. Ältere Installationen ohne diesen
Eintrag behalten ihr bisheriges Verhalten.

### Starter-Paket („Nicht nackt starten“)

Findet CLAUDiA danach noch keinen Online-Key, bietet ein Dialog einmalig (`starter_offered=true`) zwei Wege an.

**„Freie Quellen & Starter-Setup laden“** erledigt Folgendes:

1. **Katalog-Quellen:** aktiviert die freien Quellen (anonyme Anbieter sofort nutzbar).
2. **Ausschlüsse:** schließt Platzhalter-, Test- und Nicht-Chat-Modelle per Muster aus (`re:`-Zeilen in
   `excluded_models.txt`; einzelne lassen sich wieder einschalten).
3. **Vorlagen:** legt die CLI-Vorlage und die Befehle `/review`, `/status`, `/git-summary`, `/explain`, `/tests`,
   `/fix` an.

Der zweite Weg heißt **„Selbst einrichten“**.

Dieselbe Konfiguration liegt als `claudia-starter-config.zip` im Projektstamm und im Release bei; einspielen über
„Setup importieren“.

## 3. Kommandozeile

| Aufruf | Wirkung |
|---|---|
| `claudia` | Oberfläche starten; der aktuelle Ordner wird Arbeitsordner |
| `claudia --help`, `-h` | Banner und alle Optionen |
| `claudia --version` | Banner und Version |
| `claudia --selftest` | gebündelte Java-Module prüfen (Exit-Code 0 = in Ordnung) |
| `claudia --headless` | ohne Fenster als Hintergrund-Klon (MCP-Server, LAN-Discovery, LLM-Pool, `delegate_task`) |
| `--port <n>` | MCP-Wunschport; belegt → automatisch der nächste freie (bis zu 19 weiter). Ohne: 47920..47929 |
| `--strict-port` | genau den `--port` nutzen; belegt → Exit-Code 1 (sinnvoll hinter einem festen SSH-Tunnel) |
| `--name <name>` | Klon-Name/ID (3–40 Zeichen a–z, 0–9, `-`), z. B. `mini-server` |
| `--local` | nur `127.0.0.1` statt LAN |
| `--bind-all` | abgesicherter Klon: auf allen Schnittstellen statt nur `127.0.0.1` |
| `--daemon` | im Hintergrund starten (`setsid`/`nohup`) und sofort zur Shell zurückkehren |
| `--no-auth` | im LAN ohne Token: nur private Netze, alle anderen Absender gesperrt (auch `lan_no_auth=true`) |

Beispiele:

```bash
claudia --headless --name mini-server              # Klon im LAN, Port 47920 (oder nächster freier)
claudia --headless --local --port 47940 --daemon   # nur lokal, im Hintergrund
```

Ein abgesicherter Klon ist immer headless und zeigt im Terminal nur `CLAUDiA 2.0.2`.

## 4. Die Oberfläche

![CLAUDiA 2.0.0: Startbildschirm mit Hintergrundmotiv, Tarantel und rotem Pfeil](docs/screenshot2.png)

![CLAUDiA 2.0.0: Chat und Code-Inspektor mit Dateibaum und Editor nebeneinander](docs/screenshot1.png)

### Kopfzeile

Die **Kopfzeile** ist ruhig und neutral, darunter liegt eine feine 2-dp-Akzentlinie. Von links nach rechts:

- **Signet und Version**
- **Anbieter-Auswahl:** ganz oben in der Liste steht **ALLE** (Standard), darunter die Anbieter von A bis Z. Mit
  **ALLE** zeigt das Modell-Menü die Modelle aller Anbieter, sonst nur die des gewählten; dabei wechselt auch das Modell
  auf das zuletzt genutzte dieses Anbieters. **ALLE** lässt das aktive Modell unverändert.
- **Modell-Auswahl:** kompakt; ein Klick öffnet das gruppierte Modell-Menü. Jeder Eintrag ist zweizeilig: vollständiger
  Name, darunter Anbieter · Zugang · alle Kennzeichen.
- **↻** direkt rechts daneben: Modelle neu suchen.
- **Vier rahmenlose Menüpunkte** ganz rechts, in fester Reihenfolge:

| Menüpunkt | Tooltip | Klick |
|---|---|---|
| **⚙ Einstellungen** | „Einstellungen (Strg+,)“ (macOS `⌘+,`) | öffnet bzw. schließt die Einstellungen |
| **Wecker (Zeitplan)** | „Zeitplan (Strg+T)“ (macOS `⌘+T`), dahinter die Zahl aktiver Aufgaben | öffnet den Zeitplan |
| **? Handbuch** | „Handbuch (F1)“ | öffnet wie F1 direkt das Handbuch |
| **Über** | „Über (Strg+I)“ (macOS `⌘+I`) | Version, Lizenz, Updates, Disclaimer |

Die Kürzel in den Tooltips folgen der eigenen Belegung (Einstellungen → Oberfläche & Darstellung → Tastenkürzel).

Die Icons tragen keinen Text, ihre Bedeutung steht im Tooltip. Sie haben keinen Rahmen, alle die gleiche
38-dp-Klickfläche und heben sich nur beim Überfahren mit der Maus ruhig ab. Auch **Über** hat keinen Rahmen mehr
(gleiche Klickfläche, Hover-Highlight).

### Chat-Tabs

**Chat-Tabs:** Unter der Kopfleiste liegt eine schlanke Tab-Leiste, die bei vielen Tabs inline scrollt (Pfeile, Mausrad,
Ziehen) und den aktiven Tab sichtbar hält.

**+** (oder `Strg+Umschalt+T`) öffnet einen neuen Tab mit Arbeitsordner und Modell des aktuellen Tabs.

Jeder Tab hat sein **eigenes Gespräch, Modell, Arbeitsordner und seinen eigenen Agenten-Lauf**. Ein Build in Tab 1
läuft im Hintergrund weiter, während du in Tab 2 ein anderes Gespräch führst. Werkzeuge eines Tabs arbeiten immer in
dessen Ordner.

Modell-Auswahl, Ordnerwechsel, Anhänge, Abbrechen (`Esc`) und Freigabe-Dialoge gelten für den angezeigten Tab.

**Eigenes Fenster:** Das Symbol **„In eigenem Fenster öffnen“** im Kopf des Gesprächs bzw. der Kachel löst den Tab heraus,
zum Beispiel für einen zweiten Monitor. Gespräch, laufende Antwort, Einstellungen und Design bleiben dieselben. Ein Tab
bleibt immer im Hauptfenster.

- **Zurück ins Hauptfenster** holt den Tab wieder in die Leiste.
- **×** am Einzel-Fenster (oder `Strg+W`): mit Inhalt kehrt der Tab zurück, ein leerer Tab wird geschlossen, bei
  laufendem Auftrag fragt CLAUDiA nach.
- Die Modell-Auswahl öffnet im Einzel-Fenster die Tab-Einstellungen (⚙). Die obere Leiste und die Seitenleiste des
  Hauptfensters gelten für das zuletzt benutzte Fenster.
- Ausgelöste Fenster öffnen sich nach einem Neustart wieder.

**Code-Fenster:** Das Symbol **„Code prüfen“** im Kopf des Gesprächs (auch im Einzel-Fenster) öffnet den Code-Inspektor
dieses Tabs. Er gehört fest zu diesem Tab und seinem Arbeitsordner: Andere Tabs sehen und steuern ihn nicht.

- **Im Hauptfenster:** In der Einzelansicht steht er rechts neben dem Gespräch (1/3 Gespräch, 2/3 Code). Wechselst du den
  Tab, wechselt er mit. **×** oder `Strg+W` (mit dem Cursor im Code) schließt ihn.
- **Herauslösen:** Das Fenster-Symbol in seinem Kopf macht daraus ein eigenes Fenster, z. B. für den zweiten Monitor. Dort
  holt **Code zurück ins Hauptfenster** ihn wieder zurück. Ungespeicherte Änderungen bleiben dabei erhalten.
- **Bei mehreren Kacheln** und bei herausgelösten Tabs öffnet er sich gleich als eigenes Fenster; das Zurückholen ist dann
  gedimmt und nennt den Grund. War er angedockt, kehrt er mit der Einzelansicht an seinen Platz zurück.
- **Breite ändern:** Die Linie zwischen Gespräch und Code lässt sich mit der Maus ziehen (Gespräch 20 bis 70 %), ebenso die
  Linie zwischen Dateibaum und Editor (Baum ab 140 dp bis zur halben Breite). Ein Doppelklick auf die Linie stellt die
  Standardbreite wieder her. Mit Tastatur-Fokus gehen auch `←`, `→` und `Pos1` (Standard). Die Breiten bleiben gespeichert.
- **Dateibaum einklappen:** Das Leisten-Symbol im Kopf des Baums lässt nur einen schmalen Streifen stehen, mit Aufklappen, Auge
  (Build- und Cache-Ordner) und Aktualisieren. Ein blauer Punkt am Aktualisieren-Symbol heißt: Das Modell dieses Tabs hat seit
  dem Einklappen Dateien angelegt oder geändert. Der Zustand gilt für alle Tabs und bleibt gespeichert.

- **Links der Dateibaum** mit der letzten Änderungszeit. Er aktualisiert sich jede Sekunde selbst. Blau gekennzeichnet ist,
  was das Modell dieses Tabs in der laufenden Sitzung angelegt oder geändert hat. Das Auge blendet Build- und
  Cache-Ordner (`build`, `node_modules`, `.git` …) ein.
- **Rechts der Editor** mit Zeilennummern und Farben für Kotlin, Java, Python, XML, JSON, Shell, HTML/CSS/JS und Markdown.
  Er öffnet Textdateien in UTF-8 bis 1 MB und 10.000 Zeilen.
- **Folge der KI** (oben, ab Werk an): Sobald das Modell dieses Tabs eine Datei anlegt oder ändert, wählt das Fenster sie aus
  und zeigt den Text schon beim Schreiben als Live-Vorschau. Danach steht dort die gespeicherte Datei an der zuletzt
  geänderten Zeile; neue Zeilen haben einen blauen Randstreifen, bis sich der Text wieder ändert. Die Statusleiste unten
  zeigt „KI schreibt: …“. Hast du ungespeicherte Änderungen, pausiert das Umschalten bis zum Speichern oder Verwerfen
  (Quadrat gelb). Wählst du selbst eine andere Datei, bleibt sie bis zum nächsten Aufruf des Modells stehen.
  Während ein CLI-Programm (z. B. `claude`) oder ein Shell-Befehl läuft, prüft das Fenster den Arbeitsordner etwa viermal je
  Sekunde und zeigt Änderungen sofort; du kannst es auch mitten im Lauf öffnen. In sehr großen Ordnern (über 20.000 Dateien)
  werden nur gemeldete und offene Dateien beobachtet. Arbeitet ein zweiter Tab im selben Ordner, erscheinen nur die gemeldeten
  Datei-Aufrufe, weil sonst unklar wäre, wer geschrieben hat. Dateien außerhalb des Arbeitsordners nennt nur die Statusleiste.
- **Speichern** und **Verwerfen** gelten für die angezeigte Datei. Ein `*` am Namen heißt: noch nicht gespeichert.
- **Änderung prüfen** wird aktiv, sobald du etwas geändert oder markiert hast. CLAUDiA speichert die Datei und schickt dem
  Modell dieses Tabs Pfad, Diff bzw. markierte Stelle und den Auftrag, Syntax, Logik, Nebenwirkungen und ungewollte
  Datenzugriffe zu prüfen. Arbeitet der Tab gerade, kommt die Anfrage in seine Warteschlange.
- **Außerhalb geändert:** Ändert das Modell oder ein anderes Programm eine Datei, die du gerade bearbeitest, bleibt dein Text
  stehen und ein Hinweis fragt, welcher Stand gelten soll.
- **Zugangsdaten:** Sieht der Dateiname danach aus (z. B. `.env`), fragt CLAUDiA vor dem Senden an das Modell nach.
- **Schließen:** Der Code-Inspektor schließt mit seinem Tab. Gibt es ungespeicherte Änderungen, fragt CLAUDiA vorher nach.

Der Prüfauftrag bittet das Modell, nichts eigenmächtig zu überschreiben. Das ist eine Anweisung, keine Sperre: Was das Modell
ändern darf, regeln weiterhin die Freigaben (Kapitel 13). Nutzen mehrere Tabs denselben Ordner und arbeiten gleichzeitig,
kennzeichnet der Baum Änderungen über die Shell nicht, weil sie sich keinem Tab sicher zuordnen lassen.

**Live-Vorschau je Modell:** Ist das Code-Fenster offen, fordert CLAUDiA die Antworten als Datenstrom an. Server, die das nicht
können, antworten wie bisher; die Vorschau erscheint dann erst, wenn der Aufruf vollständig ist. Bei der Claude CLI ergänzt
CLAUDiA dafür `--include-partial-messages` (nur mit eingeschaltetem Live-Fortschritt). Bei anderen CLI-Programmen und bei
Shell-Befehlen springt das Fenster erst nach deren Ende zur zuletzt geänderten Datei.

Das kleine **Quadrat** im Tab zeigt den Stand:

| Quadrat | Bedeutung |
|---|---|
| **blau pulsierend** | arbeitet |
| **gelb** | wartet auf Freigabe (der Dialog erscheint, sobald du den Tab öffnest) |
| **grün** | im Hintergrund fertig geworden, noch nicht angesehen |
| **leer** | bereit |

- **Titel:** entsteht aus der ersten Nachricht.
- **Umbenennen:** per Doppelklick (Enter übernimmt, Esc verwirft, leer = wieder automatisch).
- **Schließen:** **×** erscheint ab zwei Tabs. Bei einem arbeitenden Tab braucht es einen zweiten Klick, der Auftrag
  wird dann abgebrochen; das Gespräch landet im Sitzungsarchiv.

**Speichern:** Offene Tabs (Titel, Ordner, Modell, Eingabe-Entwurf und das sichtbare Gespräch) speichert CLAUDiA in
`~/.config/claudia/tabs.json` (0600) und stellt sie beim nächsten Start wieder her. Das Modell bekommt die früheren
Fragen und Antworten wieder als Kontext.

Headless-Instanzen und abgesicherte Klone haben genau ein Gespräch und speichern keine Tabs.

### Seitenleiste, Karten und Gespräch

**Seitenleiste:** Die Karte **ARBEITSORDNER** zeigt nur den gewählten Arbeitsordner mit dem Ordner-Symbol („Ordner
wechseln …“). Fremde Git-Repositories der Festplatte werden nicht aufgelistet.
Eingeklappt öffnet das Ordner-Symbol der schmalen Leiste direkt dieselbe Ordnerauswahl.

Die Aktionen der Karten sind kleine Symbol-Knöpfe in der jeweiligen Zeile (Ordner, Sprechblase = Kanal-Chat, Zahnrad =
Kanäle bzw. MCP, Knoten = Klone); was sie tun, steht im Tooltip. Nur diese Symbole sind klickbar – ein Klick auf Pfad,
Namen oder Status löst nichts aus.

**Karten:** Alle Karten und Abschnitte – Gespräch, Cockpit, Einstellungen, Admin-Overlay und Dialoge – haben denselben
ruhigen Kartenkopf im Stil von meshchōsei:

- **Fläche:** neutral, mit feinem Rahmen.
- **Farbbalken:** links, vertikal, 4 dp, in Bauhaus-Blau, -Gelb, -Rot oder -Grün.
- **Titel:** daneben in Textfarbe.
- **Aktionen:** rechts.

Die linke Navigation in Einstellungen und Hilfe ist zweizeilig (Icon, Titel, kurzer Untertitel; aktiver Punkt dezent
hinterlegt und eingefärbt). Sie endet unten mit der dreifarbigen Bauhaus-Linie Rot · Gelb · Blau.

Design- und Sprachumschalter unten rechts sind quadratische Kacheln; alle Dialog-Knöpfe sind ruhige kantige
Kontur-Knöpfe.

**Gespräch:** Antworten, Werkzeugaufrufe, Freigaben und Systemmeldungen stehen chronologisch; Text ist markierbar. Es
gibt Knöpfe zum Kopieren einzelner Einträge oder des ganzen Verlaufs („Alles kopieren“). „Verlauf löschen“ startet eine
neue Sitzung, die alte wandert ins Sitzungsarchiv.

### Neu in 2.0.2 – Modularisierte Architektur

- **Wartungs-Release:** Der Quellcode von Kern (`Claudia.kt`) und Oberfläche (`ui/App.kt`) ist in kleinere thematische Dateien
  aufgeteilt. An Bedienung, Aussehen und gespeicherten Daten ändert sich nichts.

### Neu in 2.0.1 – Standard-Hintergrundbild

- **Hintergrundbild korrigiert:** Das mitgelieferte Bild zeigt jetzt die Tarantel mit dem roten „CLAUDiA“-Pfeil; in 2.0.0 fehlte
  der Pfeil. Ein selbst gewähltes Bild bleibt unverändert.

### Neu in 2.0.0 – Code-Fenster

- **Code-Fenster je Tab:** Symbol „Code prüfen“; fest an Tab und Arbeitsordner gebunden (siehe „Code-Fenster“). Es steht neben
  dem Gespräch oder als eigenes Fenster.
- **Dateibaum:** mit Änderungszeit, selbst aktualisierend, Änderungen des Modells blau gekennzeichnet; einklappbar.
- **Nach dem Neustart:** geöffnete Code-Inspektoren sind wieder da, angedockt oder als eigenes Fenster wie zuvor.
- **Ruhiger Start:** gleiche Statusmeldungen nur einmal; Katalog-Meldung nur bei geänderten Daten.
- **Trennlinien:** Breite von Gespräch, Dateibaum und Editor mit der Maus ziehen.
- **Folge der KI:** zeigt live, welche Datei das Modell gerade schreibt; pausiert bei eigenen ungespeicherten Änderungen.
- **Editor:** Zeilennummern, Farben je Sprache, Speichern und Verwerfen.
- **Änderung prüfen:** eigene Änderung mit einem Klick vom Modell desselben Tabs prüfen lassen.
- **Hintergrundbild:** eigenes Bild wählen, Größe regeln, an neun Positionen ausrichten, nur im Hauptfenster zeigen oder
  abschalten; Texte bleiben lesbar.
- **Datei- und Ordnerauswahl:** ein eigenes Fenster für alle Pfade, das nichts blockiert (siehe „Datei- und Ordnerauswahl“ in Abschnitt 5).

### Neu in 1.6.0 – Eigene Fenster, Tab-Einstellungen, Hintergrundbild

- **Eigene Fenster:** Tabs und Kacheln als Einzel-Fenster herauslösen und zurückholen (siehe „Eigenes Fenster“).
- **Tab-Einstellungen:** `⚙` an jedem Tab; ein neuer Tab öffnet sie gleich.
- **Anbieter-Auswahl:** **ALLE** oder ein einzelner Anbieter in der Kopfzeile; bei Fehlern mit Grund.
- **Modelllisten:** vollständig je Anbieter (auch Google Gemini); bei Netz- oder Serverfehlern gilt die letzte Liste.
- **Automatische Neuversuche:** bei Zeitüberschreitung, Netzfehlern und HTTP 429/500/502/503/504.
- **Hintergrundbild:** `background.png` mit Deckkraft-Regler.
- **Scrollbalken:** einheitlich 6 px in allen Bereichen.

### Neu in 1.5.3 – Schleifenschutz und Vorlagen bearbeiten

- **Schleifenschutz:** Derselbe Werkzeugaufruf (Name und normalisierte Parameter) direkt nacheinander wird beim 2. Mal nicht
  erneut ausgeführt; das Modell erhält den Hinweis, das vorhandene Ergebnis oder `search_in_files` zu nutzen.
- **Abbruch beim 3. Mal:** Versucht das Modell es trotzdem ein drittes Mal in Folge, endet die Aufgabe mit einer klaren
  Meldung. „weiter“ setzt sie fort. Gesperrte oder abgelehnte Aufrufe behandelt weiterhin die Sperr-Bremse.
- **Prompt-Vorlagen:** Stift zum Bearbeiten (siehe „Prompt-Vorlagen“), Papierkorb zum Löschen.

### Neu in 1.5.2 – Kacheln umordnen

- **Pfeil `←` vor dem `×`:** schiebt die Kachel um eine Position nach links. Die erste Kachel wandert ans Ende.
- **2×2-Raster:** unten rechts → unten links → oben rechts → oben links → unten rechts.
- **Reihenfolge:** wird sofort gespeichert und bleibt über den Neustart erhalten.
- **LAN-Erkennung:** Gerade gefundene Instanzen gehen beim gleichzeitigen Aufräumen der Liste nicht mehr verloren.

### Neu in 1.5.1 – Git-Monitor und lesbares Handbuch

- **Git-Repository-Monitor:** meldet neue Issues, Kommentare und Pull/Merge Requests von **GitHub**,
  **Codeberg/Gitea/Forgejo** und **GitLab**, auch von selbstgehosteten Servern (Kapitel 22).
- **Sparsam und ruhig:** ETag-Caching, Filter für eigene Kommentare und auf Wunsch Weiterleitung an einen aktiven Kanal.
- **Lesbares Handbuch:** kurze Absätze und Schritt-für-Schritt-Listen. In der App erhalten Handbuch, Datenschutz,
  Lizenz und Suchtreffer klare Abstände.

### Neu in 1.5.0 – Kanäle, Klon-Admin, Sparmodus, Warteschlange

- **Nachrichtenkanäle:** Matrix, Telegram, ntfy, E-Mail und MeshCore mit Status **KANÄLE** in der Seitenleiste
  (Kapitel 22).
- **Klon-Admin:** Live-Status und Fernsteuerung über MCP, Kanal-Übergabe an Schwestern, Rufname, Ablaufzeit und
  `/wipe <PIN>` (Kapitel 15, 16 und 22).
- **Token-Sparmodus** ohne Werkzeug-Schema (global, je Tab, je Kanal) und getrennte Zähler für Neu-Input, Cache-Read
  und Output.
- **Prompt-Warteschlange** mit **Anhängen** (`Strg+Enter`), Einzel-Löschen und Schutzabfrage beim Schließen.
- **Oberfläche:** Das Eingabefeld wächst nach oben über das Gespräch, die Seitenleisten-Symbole sind rahmenlos, der
  eigene MCP-Server hat einen Ein/Aus-Schalter.

### Neu in 1.1.1 – Tooltips

Tooltips erscheinen nach 600 ms unter ihrem Knopf, ohne Platz darüber (schmale Seitenleiste: links daneben), und
verdecken ihn nicht mehr. Auch „Senden“ am unteren Fensterrand bleibt anklickbar.

### Neu in 1.1.0 – Tastenkürzel und Tooltips

- **Fenster-Layout:** `Strg+Umschalt+1` / `2` / `3` / `4` (Einzelansicht, 2 bzw. 3 Tabs nebeneinander, `2×2`-Raster).
- **Seitenleiste:** `Strg+Umschalt+B` klappt die rechte Seitenleiste ein und aus.
- **Tooltips:** Alle Layout-Symbole, `◧`, `📁`, die Tab- und Kachel-Knöpfe und die Menüpunkte zeigen ihr Kürzel. Die
  vollständige Liste steht in den Einstellungen (Kapitel 5).

### Neu in 1.0.0 – Meilenstein

- **Multi-Tab-Fenstermodus** `1 / 2 / 3 / 2×2` mit Seitenleiste wie in Chrome: Die vier Layout-Symbole stehen in ihrer
  Kopfzeile neben dem Klappschalter, eingeklappt untereinander (`◧`, `📁`, 1, 2, 3, 2×2).
- **Außerdem:** benannte, wiederherstellbare Tabs mit eigenen Tab-Preferences, Token-Tracking mit Reset und Warnlimit,
  System-Check für alle Klone und CLI-Harnesses, Arbeitsprofile und Komplett-Backup.
- **Lizenz:** CLAUDiA steht jetzt unter der GPL-3.0.

### Neu in 0.9.39 – Schmale Kacheln

- **Platzhalter:** Er bleibt im Eingabefeld immer einzeilig und wird bei Platzmangel zu „Aufgabe für CLAUDiA …“.
- **Schmale Kacheln:** Unter 360 dp Kachelbreite sind Senden und Stopp Symbole.
- **Leere Kachel:** hat kein Eingabefeld, sondern `+ Neuer Chat-Tab` und **Tab wiederherstellen** für geschlossene
  benannte Tabs.
- **Angezeigte Kachel:** erkennbar am Akzentbalken links in der abgesetzten Titelleiste.
- **Tab-Preferences** (`⚙`): Das aktive Modell steht ganz oben mit dem Hinweis **Globaler Standard** oder **Nur für
  diesen Tab** und ist in der Liste markiert.
- **„Fenster & Tabs verwalten“:** Ein **Klick auf den Eintrag** öffnet den Tab; dahinter stehen nur noch **Stift**
  (umbenennen) und **Papierkorb** (endgültig löschen).
- **Token-Tooltip:** Beim Überfahren von Tab-Name oder Zähler in der Kachel-Titelleiste erscheint derselbe wie in der
  Tab-Leiste.
- **Eingeklappte Seitenleiste:** zeigt nur noch Aufklappen und Arbeitsordner (seit 1.0.0 darunter die Layout-Symbole).

### Neu in 0.9.38 – Tab-Preferences, Werkzeuge An/Aus und Kacheln

- **Tab-Namen** ändert man direkt in der Leiste (Doppelklick oder Stift, `Enter`).
- **Tab-Einstellungen:** Benannte Tabs haben ein **⚙** mit eigenen Einstellungen (Modell, Arbeitsordner, Arbeitsprofil,
  Werkzeuge, System-Prompt-Zusatz), die nur für diesen Tab gelten.
- **Token-Sparmodus (ohne Werkzeuge)** (Einstellungen → Modelle & Katalog oder je Tab) und das Profil „Vorsichtiger
  Prüfer“ senden kein Werkzeug-Schema mit; das Modell kann dann weder lesen noch ausführen.
- **Layout-Symbole:** Oben standen vier als Blatt-Umrisse (ein Blatt, zwei bzw. drei gestapelte Blätter, vier Quadrate).
- **Seitenleisten-Symbol:** sitzt oben an der rechten Seitenleiste; eingeklappt bleibt eine schmale Symbol-Leiste (seit
  0.9.39 nur Aufklappen und Arbeitsordner).
- **Kacheln:** Jede hat ein **×**; ihre Stelle bleibt danach leer. Die angezeigte Kachel erkennt man nur an ihrer
  Titelleiste – einen farbigen Außenrahmen gibt es nicht.

### Neu in 0.9.37 – Fenster- & Tab-Verwaltung und Schutzabfrage beim Schließen

**Fenster & Tabs verwalten** (*Einstellungen → Profile & Sitzungen → „Fenster & Tabs verwalten“*) listet:

- alle offenen Tabs,
- arbeitende Tabs,
- Tabs, deren Fenster geschlossen ist und deren Auftrag im Hintergrund weiterläuft,
- geschlossene benannte Tabs.

Je Tab stehen dort Name, Status (offen / arbeitet / arbeitet im Hintergrund / geschlossen), Arbeitsordner, Modell,
Token-Stand (mit Limit) und Anzahl der Nachrichten.

- **Klick auf den Eintrag:** zeigt einen offenen Tab, holt einen Hintergrund-Tab zurück in die Leiste bzw. stellt einen
  geschlossenen wieder her.
- **Stift:** vergibt einen neuen, einmaligen Namen (auch für geschlossene Tabs).
- **Papierkorb:** entfernt den Tab endgültig – offene und arbeitende Tabs erst nach einer Sicherheitsabfrage,
  geschlossene mit einem zweiten Klick.

**Schließen eines arbeitenden Tabs** (× oder Strg+W): Statt blind zu schließen, fragt CLAUDiA.

| Wahl | Folge |
|---|---|
| **1 Fenster so lassen** | nichts ändert sich |
| **2 LLM weiterlaufen lassen & Fenster zu** | Der Tab verschwindet aus der Leiste, der Auftrag läuft fertig; das Ergebnis wird im benannten Tab bzw. im Sitzungsarchiv gesichert und ist beim Wiederherstellen vollständig da. |
| **3 Beenden & Fenster schließen** | Auftrag sofort abbrechen; ein benannter Tab bleibt wiederherstellbar. |
| **4 Beenden & Tab endgültig löschen** | Auftrag abbrechen, Tab vollständig entfernen, auch aus `named_tabs.json`. |

Freie Tabs schließen wie bisher ohne Rückfrage.

**Komplett-Backup:** `named_tabs.json` und `token_stats.json` sind jetzt Teil von Export und Restore. Beide enthalten
Verläufe bzw. Nutzungsdaten und werden nach dem Einspielen mit Rechten `0600` angelegt.

### Neu in 0.9.36 – Token-Tracking und benannte Tabs

**Token-Zähler je Modell:** CLAUDiA zählt nach jeder Antwort Eingabe- und Ausgabe-Tokens – einheitlich über alle
Backends:

- **`usage`** (OpenAI-kompatibel: OpenAI, OpenRouter, Ollama, LM Studio, Lemonade, FreeLLMAPI, Kilo, Katalog-Anbieter;
  auch das Anthropic-Format mit Cache-Tokens).
- **`usageMetadata`** (Gemini).
- **Claude CLI:** das `usage` des `result`-Ereignisses aus `stream-json`.
- **Ohne Meldung** (z. B. CLI-Programme mit reiner Textausgabe): CLAUDiA schätzt ≈ 4 Zeichen je Token und kennzeichnet
  das im Popover („geschätzt“).

Gespeichert wird dauerhaft je Modell in `token_stats.json`. Bei Ausweichmodellen (Rate-Limit) zählt das Modell, das
wirklich geantwortet hat.

**Wo die Zähler stehen:**

- **In der LLM-Auswahl:** hinter jedem Modell der Gesamtverbrauch (`48,2k Tok`). Klick darauf klappt unter dem Modell
  Eingabe/Ausgabe/Gesamt, **Reset** und das **Warnlimit** auf (`50000`, `50k`, `1,5M`; leer = kein Limit; Enter oder
  „Setzen“).
- **Je Tab:** hinter dem Tab-Namen sein eigener Verbrauch (`meshchosei · 12,4k`), in Kacheln im Kachel-Kopf. Reicht der
  Platz im Tab nicht, wird der Zähler ausgeblendet.
- **Tooltip:** zeigt beim Überfahren sofort den vollen Namen, Eingabe/Ausgabe/Gesamt und das Limit (die Blase liegt
  unter dem Zeiger und blockiert keine Klicks).
- **Tab-Popover:** öffnet sich per Klick auf den angezeigten Tab oder seinen Zähler: Name vergeben/ändern, Token-Zähler
  des Tabs zurücksetzen, Warnlimit für diesen Tab.

**Warnlimit:** Ab 80 % wird der Zähler gelb, ab dem Limit rot. Die Antwort, die das Limit erreicht, schreibt einmalig
einen roten Hinweis in den Verlauf. Solange das Limit erreicht ist, steht über der Eingabe ein roter Warnbalken mit
„Reset“. Das Limit warnt nur – Anfragen werden nicht blockiert.

**Benannte Tabs:**

- **Eindeutig:** Ein eigener Name (Tab-Popover oder Doppelklick) ist einmalig – über offene und geschlossene benannte
  Tabs, ohne Groß-/Kleinschreibung.
- **Dauerhaft:** Benannte Tabs bleiben beim Schließen erhalten. Name, Verlauf (bis 2000 Einträge), Arbeitsordner,
  Modell, Arbeitsprofil, Token-Stand und -Limit landen in `named_tabs.json`.
- **Wiederherstellen:** **⟲** neben `+` listet sie. Klick öffnet den Tab wieder (das gespeicherte Arbeitsprofil wird
  wieder eingestellt – es gilt für alle Tabs), **×** zweimal löscht endgültig.
- **Leerer Name:** macht den Tab wieder automatisch benannt (und beim Schließen nicht mehr gespeichert).

### Neu in 0.9.35 – Multi-Tab-Arbeitsmodus

**Layout-Wahl** an der rechten Seitenleiste (ausgeklappt nebeneinander neben dem Klappschalter, eingeklappt
untereinander unter `◧` und `📁`):

| Symbol | Ansicht |
|---|---|
| **1** | Einzelansicht mit Tab-Leiste |
| **2** | zwei Tabs nebeneinander, je 50 % |
| **3** | drei Tabs, je ⅓ |
| **2×2** | vier Tabs im Raster, zwei oben, zwei unten |

Jede Kachel hat einen ruhigen 1-px-Rahmen und einen eigenen Kopf:

- **Live-Punkt:** blau pulsierend = arbeitet/streamt, gelb = wartet auf Freigabe, grün = neu fertig, leer = bereit.
- **Tab-Wähler ▾:** jeden offenen Tab in diese Kachel legen (steht er schon in einer anderen Kachel, tauschen beide)
  oder „+ Neuer Chat-Tab“.
- **Modell** des Tabs.
- **Pfeil `←`** (ab 1.5.2): Kachel um eine Position nach links schieben; die erste wandert ans Ende.

Darunter folgen der volle Verlauf und ein eigenes Eingabefeld. Alle sichtbaren Tabs laufen und streamen gleichzeitig.

Ein Klick oder Tippen in eine Kachel macht ihren Tab zum angezeigten Tab (hervorgehobene Titelleiste). Modell-Auswahl
oben, Freigaben, `Esc` und die Tab-Kürzel gelten dann für ihn. Gibt es weniger Tabs als Kacheln, bietet die freie
Kachel „+ Neuer Chat-Tab“ an.

**Arbeitsmodus** (`F11` / `Strg+Umschalt+M`):

- maximiert das Fenster,
- klappt die rechte Seitenleiste zur Symbol-Leiste ein,
- wechselt aus der Einzelansicht auf „2 nebeneinander“.

Das **Seitenleisten-Symbol** an der Leiste klappt die Seitenleiste (auch ohne Arbeitsmodus) auf und wieder zu. Erneut
`F11` stellt die vorherige Fenstergröße und die Seitenleiste wieder her (das gewählte Layout bleibt).

**Über den Neustart** (ab 0.9.39): Layout, Tab je Kachel (auch leere Kacheln), Seitenleiste und Arbeitsmodus werden bei
jeder Änderung sofort mit den Tabs in `tabs.json` gespeichert und beim Start wiederhergestellt.

### Neu in 0.9.34 – Klon-Status, Arbeitsprofile, Komplett-Backup, Sitzungswerkzeuge, System-Check

**Klon-Status** direkt in der Karte **CLAUDiA-KLONE** (Seitenleiste und Einstellungen → Klone):

- Unter jedem abgesicherten Klon eine kompakte Zeile `Port · geprüft HH:MM:SS`.
- Darunter – nur falls hier geplant – der nächste Auftrag (bzw. „Wartet auf Ergebnis“).
- **↻** oben rechts neben dem Einklapp-Pfeil prüft sofort.
- Keine eigene Monitor-Karte mehr.

**Einstellungen neu geordnet:** „Klone & Gedächtnis“ heißt jetzt **Klone**. Das Gedächtnis (global & Projekt) liegt
unter **Profile & Sitzungen**, zusammen mit Arbeitsprofilen, Sitzungssuche und Vorlagen.

**Arbeitsprofile** (Einstellungen → Profile & Sitzungen):

| Profil | Verhalten |
|---|---|
| **Code-Werkstatt** | alles wie gewohnt |
| **Recherche & News** | Schreiben, freigabepflichtige Shell-Befehle, MCP-Aufrufe und `analyze` werden abgelehnt |
| **Vorsichtiger Prüfer** | jede freigabepflichtige Aktion wird abgelehnt |

Lesende Werkzeuge laufen immer; das Profil steht in `config.properties` (`agent_role`).

**Sitzungssuche, Prompt-Vorlagen, Verlauf verdichten** (ebenda):

- **Sitzungssuche:** Volltextsuche im Sitzungsarchiv.
- **Vorlagen** (`prompt_templates.json`): mit „Einfügen“ ins Eingabefeld samt vorgeschlagenem Profil. Der Stift
  öffnet Titel und Text direkt unter dem Eintrag: „Speichern“ ersetzt ihn an derselben Stelle, „Abbrechen“ verwirft die
  Änderung. Der Papierkorb löscht die Vorlage.
- **Verlauf verdichten:** legt den Volltext ins Archiv und ersetzt ältere Gesprächsteile im Modell-Kontext durch eine
  kurze Zusammenfassung (die Anzeige bleibt).

**Komplett-Backup** (Einstellungen → Backup & Restore): Das Setup-Archiv enthält jetzt auch `schedules.json` und
`prompt_templates.json`; mit verschlüsselten Keys zusätzlich die gebauten Klone (`clones.enc`, AES-256-GCM).

**System-Check** (Einstellungen → System-Check) prüft:

- **Dienste:** ssh-Client, Ollama/Lemonade/FreeLLMAPI/OpenRouter, MCP-Server.
- **Klone:** alle aus Einstellungen → Klone (abgesicherte, Remote-/LAN-Klone wie `bunker`, verbundene Schwestern) mit
  Erreichbarkeit und laufender Version – z. B. `bunker · erreichbar (v0.9.31 – ältere Version, Update nötig)` in Gelb,
  aktuelle Version grün.
- **Schreibrechte.**

Die Ergebnisse sind grün/gelb/rot. Lange Prüfzeilen brechen um statt abgeschnitten zu werden.

**CLI-Agenten / Harnesses** (Abschnitt im System-Check): Claude Code (`claude`), OpenAI Codex CLI (`codex`), Hermes
(`hermes`), Gemini CLI (`gemini`), Aider (`aider`), OpenCode (`opencode`) und Antigravity (`antigravity`).

Gesucht wird wie bei den CLI-Backends: `PATH`, `~/.local/bin`, `~/.claude/local`, `~/.npm-global/bin`,
nvm/volta/fnm/bun/pnpm, der `PATH` der Login-Shell und `/usr/local/bin`.

| Ergebnis | Anzeige |
|---|---|
| **Gefunden** | grün mit Pfad und `--version`, z. B. `~/.local/bin/claude (Claude Code 2.0.14)` |
| **Nicht installiert** | grau „nicht installiert (optional)“ |
| **Fehlt, aber als CLI-Backend eingetragen** | gelb |

Die CLI-Backends (`cli_backends.txt`) finden ihre Programme jetzt über dieselbe erweiterte Suche.

### Ältere Neuerungen (0.9.33 und 0.9.32)

**Tooltips blockieren keine Klicks (neu in 0.9.33).** Die Sprechblasen erscheinen mit 28 dp Abstand unter dem
Mauszeiger und nehmen keinen Fokus. So lassen sich auch die kleinen Palettenbalken bei sichtbarem Tooltip jederzeit
direkt anklicken.

**Eigene Nachricht bearbeiten (neu in 0.9.32).** An jeder eigenen Nachricht (`DU`) steht ein dezentes **✎** (Tooltip
„Nachricht bearbeiten & ab hier neu senden“; nur sichtbar, solange der Tab nicht arbeitet).

1. **Klick** auf ✎ übernimmt den Text ins Eingabefeld.
2. **Hinweis** darüber: „Bearbeite Nachricht – beim Senden werden nachfolgende Antworten ersetzt“ mit **Abbrechen** (der
   Verlauf bleibt dann unverändert).
3. **Erst beim Senden** entfernt CLAUDiA diese Nachricht und alles danach aus dem Tab – sichtbaren Verlauf **und** den
   Gesprächskontext des Modells – und sendet den korrigierten Text als neuen, sauberen Stand.

So braucht eine Korrektur keine Tokens für Irrwege und der Verlauf enthält keine widersprüchlichen Korrektur-Schleifen
(wie „Edit & Retry“ im Web).

Das Claude-CLI-Backend ist in CLAUDiA zustandslos (es bekommt den Kontext bei jedem Aufruf aus dem Gespräch des Tabs),
trägt also nach dem Kürzen ebenfalls nichts Altes mehr mit.

Bereits ausgeführte Werkzeug-Aktionen (Dateien, Befehle) werden dadurch **nicht** rückgängig gemacht. Das
Sitzungsarchiv und der MCP-Verlauf früherer Gespräche bleiben unberührt.

### Warteschlange

**Warteschlange („Anhängen“):** Arbeitet der Tab noch, steht neben **Stopp** der Knopf **Anhängen** (auch
`Strg+Enter`).

- **Einreihen:** Er reiht den Text samt Anhängen ein. Nach jedem regulär beendeten Lauf sendet CLAUDiA den nächsten
  Eintrag (der Reihe nach, je Tab).
- **Anzeige:** Über der Eingabe zeigt die Leiste **Warteschlange** die wartenden Aufträge; am Tab steht `+2` usw.
- **Entfernen:** `×` entfernt einen Auftrag, das gestreifte Mülleimer-Symbol leert die Warteschlange.
- **Angehalten:** Nach **Stopp**, einem Fehler oder einem Neustart ist sie angehalten, nichts wird verworfen;
  **Warteschlange fortsetzen** lässt sie weiterlaufen.
- **Tab schließen:** Wird ein Tab mit wartenden Aufträgen geschlossen (`×` oder `Strg+W`), fragt CLAUDiA vorher nach.
- **Im Hintergrund:** Läuft ein geschlossener Tab weiter und bleibt seine Warteschlange nach einem Fehler angehalten,
  kehrt er in die Tab-Leiste zurück.

### Eingabe und Anhänge

**Eingabe:** Das Feld startet einzeilig und wächst mit mehrzeiligem Text nach oben. Der Eingabebereich (samt
Warteschlange) legt sich dabei über den unteren Teil des Verlaufs, der seine Höhe behält; die Kopfleiste bleibt immer
frei. Ab etwa 80 % der Verlaufsfläche wächst das Feld nicht weiter, sondern bekommt eine Bildlaufleiste.

- **Senden:** `Strg+Enter`.
- **Abbrechen:** `Esc` bricht eine laufende Antwort ab.
- **Fortschritt:** Während einer Antwort zeigt eine kompakte Zeile über der Eingabe den aktuellen Schritt
  (`▸ Denke nach … (Schritt 3/80)`, `▸ Lese …`, `▸ Bearbeite …`, `▸ Führe aus …`, `▸ Delegiere an Klon …`).
- **Befehle:** Eine Eingabe, die mit `/` beginnt, ist ein eigener Befehl (Kapitel 7); passende Befehle erscheinen als
  Vorschläge über dem Feld.

Alle Eingabefelder der App sind einheitlich 38–40 dp hoch, alle Knöpfe ruhig mit hauchfeiner 1-dp-Kontur und einer
Füllung eine Nuance neben der Kartenfläche.

**Büroklammer** bzw. Drag & Drop hängen Dateien und Bilder an, auch während eines laufenden Auftrags (für den nächsten
Eintrag der Warteschlange):

- **Text, Code, Logs** (bis 5 MB, ab 100 000 Zeichen gekürzt) gehen als markierte Blöcke mit.
- **Bilder** (`.png`, `.jpg`, `.webp`, `.gif`, bis 8 MB) gehen bei Modellen mit Kennzeichen „Vision“ als Bild mit;
  reine Text-Modelle bekommen einen Hinweis.
- **Höchstens 10 Anhänge** je Nachricht. **Stopp** bricht eine laufende Aufgabe ab.

### Cockpit, Einstellungen und Editor

**Cockpit (rechte Spalte):** reine Status- & Schnellzugriffsleiste ohne Einstellungs-Kasten (Einstellungen über das
Zahnrad oben). Die Symbol-Knöpfe in den Karten MCP und Klone springen direkt zum Reiter **MCP** bzw. **Klone**.

Inhalt von oben nach unten:

- **Arbeitsordner** (mit Ordner-Symbol zum Wechseln)
- **MCP-Server** (eingehend und extern)
- **Externe Hinweise** (`post_claudia_review`)
- **CLAUDiA-Klone** mit Mutter-Anzeige
- **Unten:** Design (System/Hell/Dunkel), Paletten (Bauhaus, Tactical, Nordic, Stealth) und Sprache (DE/EN)

**Einstellungen** (Zahnrad oder `F2`) – großes Overlay mit vier Kategorien:

1. **Modelle & Katalog** – Hinweise der Modellsuche, Erreichbarkeits-Check, FreeLLMAPI-Gateway, Anbieter (Keys, an/aus,
   aufklappbare Modell-Listen mit Aktiv/Ausgeschlossen), eigener Endpunkt, Katalog-Quellen, CLI-Backends.
2. **MCP & Vernetzung** – eingehender MCP-Server (URL, Token, JSON-Konfiguration) und externe MCP-Server.
3. **Klone** – CLAUDiA-Klone (Liste, Remote-Klon hinzufügen, abgesicherten Klon bauen, LAN, Team-Secret),
   Setup umziehen. Das Gedächtnis liegt unter **Profile & Sitzungen** (mit Arbeitsprofilen, Sitzungssuche, Vorlagen).
4. **Sicherheit** – „Im Nutzerverzeichnis automatisch erlauben“ und die Regeln im Überblick.

Schließen mit **Fertig** oder `Esc`; die zuletzt gewählte Kategorie bleibt gemerkt.

**Konfig-Editor:** Katalog-Quellen, CLI-Backends und beide `memory.md` öffnen sich als großer Editor über dem Gespräch
(Zeilennummern, Rückgängig/Wiederholen, Kopieren/Einfügen, Speichern).

**Prüfen** checkt die Datei lokal (Syntax, URLs, Programme, Grenzen) und lässt sie danach mit geschwärzten Keys vom
aktuellen Modell einschätzen. Ein vollständiger Verbesserungsvorschlag lässt sich übernehmen.

## 5. Tastenkürzel

Kürzel wirken im ganzen Fenster. Sie stehen nicht auf den Knöpfen, sondern in deren **Tooltips**.

Beim Überfahren zeigt jedes dieser Elemente eine Sprechblase mit Beschreibung und Kürzel:

- **Layout-Symbole** (`1`, `2`, `3`, `2×2`)
- **Seitenleisten-Schalter** `◧` und **Ordner-Symbol** `📁`
- **Tab- und Kachel-Knöpfe** (`+` neuer Tab, `↺` benannte Tabs wiederherstellen, `✎` umbenennen, `⚙` Tab-Einstellungen an jedem Tab,
  `←` Kachel nach links, `×` schließen); ein neuer Tab öffnet seine Einstellungen gleich (`Enter` übernimmt)
- **Automatische Neuversuche:** Bei Zeitüberschreitung, Netzfehlern und HTTP 429/500/502/503/504 bis zu zweimal (nach 4 und 10 s), abbrechbar über Stopp; nicht bei CLI-Programmen und Teilaufträgen eines Klons
- **Senden/Stopp**, jeder **Menüpunkt** der Kopfleiste und jede **Kategorie** der Einstellungen

Beispiele sind *„2 Tabs nebeneinander (Strg+Umschalt+2)“*, *„Seitenleiste einklappen (Strg+Umschalt+B)“* oder
*„Neuer Chat-Tab (Strg+Umschalt+T)“*. Die Blase liegt nie auf dem Element und nimmt keine Klicks an. Die Kürzel darin
folgen der eigenen Belegung.

Die **vollständige Liste** steht unter **Einstellungen → Oberfläche & Darstellung → Alle Tastenkürzel**. Sie ist
gegliedert nach *Belegbar*, *Fenster & Ansicht*, *Chat-Tabs*, *Eingabe & Senden*, *Gesprächsverlauf*, *Modell-Auswahl*,
*Editor & Formulare* und *Code-Fenster*. Dieselbe Liste zeigt die Hilfe (`F1`) im Abschnitt „Tastenkürzel“.

### Belegbare Kürzel

Frei belegbar unter **Einstellungen → Oberfläche & Darstellung → Tastenkürzel** (gespeichert in
`~/.config/claudia/shortcuts.json`):

| Aktion | Linux / Windows | macOS |
|---|---|---|
| **Neuer Chat** (alte Sitzung ins Archiv) | `Strg+N` | `⌘+N` |
| **Chat leeren** (ohne Archiv) | `Strg+L` | `⌘+L` |
| **Laufende Antwort abbrechen** | `Esc` | `Esc` |
| **Modell-Auswahl öffnen** | `Strg+M` | `⌘+Umschalt+M` |
| **Einstellungen öffnen** | `Strg+,` | `⌘+,` |
| **Handbuch / Hilfe** öffnen bzw. schließen | `F1` | `F1` |
| **Gesamten Chat kopieren** | `Strg+Umschalt+C` | `⌘+Umschalt+C` |
| **Eingabefeld fokussieren** | `Strg+Umschalt+I` | `⌘+Umschalt+I` |
| **Zeitplan öffnen** | `Strg+T` | `⌘+T` |
| **„Über“-Dialog** öffnen bzw. schließen | `Strg+I` | `⌘+I` |
| **Einzelansicht** (1 Tab) | `Strg+Umschalt+1` | `⌘+Alt+1` |
| **2 Tabs nebeneinander** | `Strg+Umschalt+2` | `⌘+Alt+2` |
| **3 Tabs nebeneinander** | `Strg+Umschalt+3` | `⌘+Alt+3` |
| **4 Tabs im 2×2-Raster** | `Strg+Umschalt+4` | `⌘+Alt+4` |
| **Rechte Seitenleiste** ein-/ausklappen | `Strg+Umschalt+B` | `⌘+Umschalt+B` |

Unter macOS gehören `⌘+Umschalt+3` und `⌘+Umschalt+4` dem System (Bildschirmfotos); deshalb nutzt die macOS-Vorgabe für
die Layouts `⌘+Alt`.

Ältere eigene Belegungen bleiben erhalten: Neue Aktionen bekommen ihre Vorgabe nur, wenn diese Kombination dort noch
frei ist. Ist z. B. `Strg+I` schon „Eingabefeld fokussieren“, bleibt „Über“ unbelegt, bis du es selbst belegst oder die
Vorgabe zurücksetzt.

**So passt du Kürzel an:**

1. **System wählen:** Oben im Kürzel-Bereich schaltet ein Klick zwischen **Linux / Windows (Ctrl)**,
   **macOS (Meta/Cmd)** und **Individuell**.
2. **Eigene Kombination:** auf das Tastenfeld der Aktion klicken („Taste drücken …“) und die neue Kombination drücken –
   das schaltet auf „Individuell“.
3. **Zurücksetzen:** **Auf Standard zurücksetzen** stellt die Vorgabe des Betriebssystems wieder her.

Ohne `Strg`, `⌘` oder `Alt` sind nur F-Tasten und `Esc` erlaubt. Ist eine Kombination doppelt belegt, steht darunter rot
**„Doppelt belegt mit: …“** (es gilt die obere Aktion der Liste).

### Feste Kürzel

**Fenster & Ansicht**

| Taste | Wirkung |
|---|---|
| `F2` | Einstellungen öffnen bzw. schließen |
| `F11` / `Strg+Umschalt+M` | Multi-Tab-Arbeitsmodus ein/aus (Vollbild, Seitenleiste eingeklappt, Tabs nebeneinander) |
| `Alt+M` | Modell-Auswahl öffnen bzw. schließen |
| `Strg+O` | Arbeitsordner wechseln |
| `Strg+R` | Modelle neu laden |
| `Esc` | zuerst das oberste Overlay schließen (Modell-Auswahl → Editor → Admin → Hilfe → Einstellungen), erst dann die Antwort abbrechen |

**Chat-Tabs**

| Taste | Wirkung |
|---|---|
| `Strg+Umschalt+T` | neuer Chat-Tab |
| `Strg+W` | Chat-Tab schließen (ab zwei Tabs) |
| `Strg+Tab` / `Strg+Bild↓` | nächster Chat-Tab |
| `Strg+Umschalt+Tab` / `Strg+Bild↑` | vorheriger Chat-Tab |
| `Alt+←` / `Alt+→` | Tab-Leiste: vorheriger / nächster Tab (mit Fokus auf der Leiste auch ohne `Alt`) |
| `Enter` / `Esc` | beim Umbenennen eines Tabs (Doppelklick auf den Tab): übernehmen / abbrechen |

**Eingabe & Senden**

| Taste | Wirkung |
|---|---|
| `Strg+Enter` | Nachricht senden, bei laufendem Auftrag anhängen (auch mit der Enter-Taste des Ziffernblocks) |
| `Enter` / `Umschalt+Enter` | Zeilenumbruch im Eingabefeld – `Enter` allein sendet nie |
| `/` am Anfang der Eingabe | eigener Befehl, z. B. `/review` – `/help` listet alle |

**Gesprächsverlauf**

| Taste | Wirkung |
|---|---|
| `Bild↑` / `Bild↓` | Gespräch seitenweise scrollen |
| `Pos1` / `Ende` | an den Anfang / das Ende des Gesprächs (Fokus im Verlauf oder leeres Eingabefeld, sonst mit `Strg`) |
| `↑` / `↓` | Gespräch zeilenweise scrollen (Fokus im Verlauf – ein Klick hinein genügt – oder leeres Eingabefeld) |
| `Strg+C` | markierten Text im Verlauf kopieren |

Während einer Antwort scrollt das Gespräch automatisch mit. Wer nach oben scrollt, um etwas nachzulesen, wird nicht
zurückgerissen. Sobald die Ansicht wieder ganz unten steht (Maus, `Bild↓`, `Ende`), scrollt sie wieder mit.

**Modell-Auswahl** (geöffnet)

| Taste | Wirkung |
|---|---|
| `↑` / `↓`, `Bild↑` / `Bild↓`, `Pos1` / `Ende` | wählbares Modell markieren (einzeln, seitenweise, erstes/letztes); `Pos1` / `Ende` springen auch bei getipptem Suchtext in der Liste |
| `Enter` / `Esc` | markiertes Modell übernehmen (bei Suchtext ohne Markierung den ersten Treffer) / schließen |
| `Alt+W` | im Klon-Modus: nur wählbare Modelle anzeigen |

**Editor & Formulare**

| Taste | Wirkung |
|---|---|
| `Strg+S` | Editor: speichern |
| `Strg+Z` / `Strg+Y` | Editor: rückgängig / wiederholen (auch `Strg+Umschalt+Z`) |
| `Esc` | Editor, Formular oder Overlay schließen |
| `Enter` | einzeilige Felder (Modell-ID, Warnlimit …): übernehmen |

**Code-Fenster**

| Taste | Wirkung |
|---|---|
| `Strg+Enter` | Änderung oder Markierung vom Modell prüfen lassen |
| `Strg+S` | Datei speichern |
| `Strg+W` | Code-Fenster schließen |
| `←` / `→`, `Pos1` | Trennlinie mit Fokus: verschieben, Standardbreite |

**Datei- und Ordnerauswahl** (geöffnet)

| Taste | Wirkung |
|---|---|
| `↑` / `↓`, `Bild↑` / `Bild↓`, `Pos1` / `Ende` | Eintrag markieren (mit `Umschalt` mehrere Dateien beim Anhängen) |
| `Enter` | Ordner öffnen bzw. Datei übernehmen; im Pfadfeld: dorthin wechseln |
| `Rücktaste` | übergeordneter Ordner |
| `Strg+Enter` | Auswahl übernehmen |
| `Esc` | zuerst die Zeile „Neuer Ordner“, dann das Fenster schließen |

### Datei- und Ordnerauswahl

Arbeitsordner, Anhänge, Hintergrundbild und Setup-Archive wählst du überall im selben Fenster:

- **Eigenes Fenster:** frei verschiebbar und in der Größe änderbar. Hauptfenster, Einzel-Fenster, Code-Fenster und laufende
  Aufträge arbeiten währenddessen normal weiter. Es gibt immer nur eines: Ein neuer Aufruf zeigt darin die neue Auswahl.
- **Zugehörigkeit:** Die Wahl gilt dem Tab, aus dem das Fenster geöffnet wurde, auch wenn inzwischen ein anderer angezeigt
  wird. Arbeitet dieser Tab gerade, lässt sich sein Arbeitsordner erst danach ändern; das Fenster nennt den Grund.
- **Tastatur:** Die Liste hat sofort den Fokus.
- **Pfadfeld:** oben, direkt beschreibbar, auch mit `~` oder relativ zum gezeigten Ordner. Der Pfeil daneben führt eine Ebene
  nach oben.
- **Schnellzugriff:** links Home, `gitprojekte` (falls vorhanden), Schreibtisch, Dokumente und Downloads.
- **Liste:** Ordner zuerst, dann Dateien mit Größe und Änderungszeit. Ein Klick markiert, ein Doppelklick öffnet. Beim Anhängen
  wählen `Strg` und `Umschalt` mehrere Dateien.
- **Ordner wählen:** Ohne Markierung gilt der gezeigte Ordner. **Neuer Ordner** legt einen Unterordner an und markiert ihn.
- **Filter:** Je nach Zweck erscheinen nur passende Dateien (z. B. `.zip`); **Alle Dateien** hebt das auf. **Versteckte zeigen**
  blendet Namen mit Punkt am Anfang ein.
- **Speichern:** Eine fehlende Endung wird ergänzt. Vor dem Ersetzen einer vorhandenen Datei fragt CLAUDiA nach.

### Maus im Gespräch und in den Modell-Menüs

**Gespräch:**

- **Scrollbalken:** rechts an der Nachrichtenliste, greifbar.
- **Markieren:** Text lässt sich mit der Maus über mehrere Nachrichten hinweg markieren und kopieren.
- **Rechtsklick → Kopieren:** schreibt die Markierung direkt in die System-Zwischenablage („✓ Kopiert“ erscheint nur,
  wenn wirklich Text kopiert wurde; ohne Markierung fehlt der Eintrag).
- **X11:** Die Markierung steht zusätzlich zum Mittelklick-Einfügen bereit.
- **Ganzes Gespräch:** Das Kopier-Icon neben dem Papierkorb in der GESPRÄCH-Leiste kopiert alles (Tooltip „Gesamten
  Chat kopieren“).

**Modell-Menüs** (oben im Hauptfenster und im Klon-Admin, Tab 4): nach Anbietern gruppiert, je Gruppe A–Z, begrenzte
Höhe mit Scrollbalken. Am unteren Rand liegt ein 40-dp-Suchfeld **„Modell oder Anbieter suchen …“** (mehrere Wörter =
alle müssen passen, `×` leert).

**Hintergrundbild:** CLAUDiA bringt ein Hintergrundbild mit. Es erscheint hinter Arbeitsfläche und Gespräch
und wächst und schrumpft mit der Fenstergröße. Die Grundfarbe bleibt darunter. Alle Einstellungen stehen unter **Einstellungen → Oberfläche & Darstellung → Hintergrundbild**, wirken sofort
in allen Fenstern und bleiben gespeichert:

- **Bild wählen …:** eigenes PNG, WebP oder JPG (höchstens 40 Megapixel). CLAUDiA merkt sich den Pfad und kopiert das Bild
  nicht. Fehlt die Datei später, erscheint das Standardbild und die Einstellungen nennen den Grund.
- **Standard (Tarantel):** zurück zum mitgelieferten Bild. Die übrigen Einstellungen bleiben.
- **Aus:** kein Hintergrundbild.
- **Ausrichtung:** neun Kästchen für Oben/Mitte/Unten × Links/Mitte/Rechts, Standard ist Unten-Links. Bezug ist der
  Chat-Bereich zwischen Kopfzeile, Seitenleiste bzw. angedocktem Code und Fensterrand, bei Einzel-Fenstern das ganze Fenster.
- **Bildgröße:** 25 % bis 150 % in 5-%-Schritten, voreingestellt 100 %. Bei 100 % hat das Bild in einem Fenster von
  1920 × 1080 seine Originalgröße; in anderen Fenstern ändert es sich im gleichen Verhältnis.
- **Deckkraft:** 10 % bis 100 % in 5-%-Schritten, voreingestellt 70 %.
- **Nur im Hauptfenster:** Einzel-Fenster zeigen dann nur die Grundfarbe. Hinter Code steht nie ein Bild.

Hinter Texten dämpft eine Fläche in der Grundfarbe das Bild so weit, dass der Kontrast mindestens 4,5 : 1 beträgt – im
Hell- und Dunkelmodus und bei jedem Bild. Ein PNG mit transparentem Hintergrund passt sich beiden Modi an.

Solange nichts gewählt ist, ersetzt eine Datei `background.png` im Konfigurationsordner (`~/.config/claudia/`) das
mitgelieferte Bild (gilt nach einem Neustart).

## 6. Zeitplan (Automationen)

**Einstellungen → Befehle & Zeitplan** (Schnellzugriff: Wecker-Icon rechts in der Kopfleiste zwischen ⚙ und **?**,
`Strg+T`): Hier legst du geplante Aufgaben an, bearbeitest, aktivierst/deaktivierst und löschst sie. Mit
**▶ Jetzt ausführen** testest du sie sofort.

Gespeichert wird in `~/.config/claudia/schedules.json` (0600, mit `last_run_date` und dem letzten Ergebnis).

### Eine Aufgabe anlegen

1. **Name und Prompt** eintragen, z. B. „Wie ist das Wetter in Shanghai?“.
2. **Ziel-Instanz** wählen: `Mutter (lokal)` oder ein verbundener Klon (Anzeigename wie `bunker`/`vserver`, Hostname
   oder ID) – dann läuft der Prompt dort per `delegate_task`.
3. **Zeitmodus** festlegen: **Feste Uhrzeit** `HH:MM` (verpasst, z. B. weil CLAUDiA beschäftigt war, wird bis zu
   2 Stunden danach nachgeholt) oder **Zeitbereich** `HH:MM – HH:MM` (läuft einmal, sobald CLAUDiA im Bereich frei ist).
4. **Tage** wählen: `Täglich`, `Mo–Fr` oder `Sa–So`. Jede Aufgabe mit Uhrzeit läuft höchstens einmal pro Tag;
   „▶ Jetzt ausführen“ zählt nicht.

### Nach Klon-Ergebnis (ab 0.9.30, nur `Mutter (lokal)`)

Mit *Wenn Klon … ein Ergebnis liefert* läuft der Prompt bei **jedem** erfolgreichen Ergebnis dieses Klons. Das gilt bei
abgeholten Ergebnissen seiner wiederkehrenden Aufträge und bei geplanten Aufgaben mit diesem Klon als Ziel (nicht bei
`delegate_task` aus dem Chat).

- **Daten:** Das Ergebnis wird dem Prompt als Daten angehängt (bis 50 000 Zeichen).
- **Warten:** Ist CLAUDiA beschäftigt, wartet es in `schedule-results.json` (höchstens 50, auch über Neustarts).
- **Tage:** Die Auswahl gilt für den Zeitpunkt des Eintreffens.
- **Abholen:** Wiederkehrende Ergebnisse holt nur die Desktop-Oberfläche ab (alle 30 s).

**Achtung:** Klon-Antworten sind fremder Text. Der Hinweis „nur Daten“ schützt nicht sicher vor darin versteckten
Anweisungen – für Folge-Aufgaben keine Befehle oder Schreibzugriffe dauerhaft freigeben, wenn dem Klon oder seinen
Quellen nicht zu trauen ist.

### Gut zu wissen

- **Bearbeiten:** Letzter Lauf und letztes Ergebnis bleiben erhalten.
- **Ergebnisse** stehen im Verlauf mit **`[Zeitplan · Name]`** und Zeitstempel.
- **Headless:** Der Zeitplaner läuft auch im `--headless`-Modus.
- **Zeitpläne eines Klons:** Die Mutter verwaltet sie über die MCP-Werkzeuge `clone_list_schedules`,
  `clone_save_schedule` und `clone_delete_schedule` (auf Headless-Klonen ohne GUI-Rückfrage, abschaltbar mit
  `headless_admin=off`).
- **Abgesicherte Klone** haben keinen eigenen Zeitplan.

### Wiederkehrende Klon-Aufträge (`schedule_task`, ab 0.9.15)

Neben dem Tages-Zeitplan kann die Mutter einem Klon einen **wiederkehrenden Prompt mit festem Intervall** geben – z. B.
„Prüfe alle 2 Stunden den freien Platz auf /var und melde Auffälliges“.

Im Chat genügt ein Satz wie *„Lass claudia-clone-v01 alle 120 Minuten den Plattenplatz prüfen“*. Das Modell ruft dafür
das Werkzeug **`schedule_task`** auf:

| action | Parameter | Wirkung |
|---|---|---|
| `add` | `instance`, `prompt`, `interval_minutes` (1–10080), optional `name`, `model`, `start_at` (`HH:MM`), `start_now` (Standard `true`, mit `start_at` `false`) | Auftrag auf dem Klon anlegen |
| `update` | `instance`, `id` (ID oder Name), nur die zu ändernden Felder (`start_at=none` entfernt den Anker, `model=default` das Auftrags-Modell) | Auftrag ändern, Zeitplan bleibt |
| `list` | `instance` | Aufträge des Klons mit nächstem Lauf, letztem Ergebnis, Anzahl Läufe und offenen Outbox-Ergebnissen |
| `remove` | `instance`, `id` (ID oder Name) | Auftrag entfernen |

**Ab 0.9.19:** Aufträge werden **immer über `schedule_task`** abgefragt (`list`) und gelöscht (`remove`) – nie die
`schedules.json` lokal lesen, denn sie liegt auf dem Klon.

In der Klon-Verwaltung (Einstellungen → Klone) zeigt jeder verbundene Klon seine wiederkehrenden Aufträge mit Name und
Intervall; das **×** daneben entfernt einen Auftrag nach Rückfrage.

**Feste Start-Uhrzeit (ab 0.9.30):** `start_at` verankert den Takt, z. B. `08:00` mit 120 Minuten → 08:00, 10:00,
12:00 …

- **Raster:** Verspätete Läufe verschieben es nicht. Es setzt sich auch vor der Start-Uhrzeit fort (um 05:00 angelegt:
  erster Lauf 06:00).
- **Zeitzone:** Es gilt die **Ortszeit des Klons**.
- **Krumme Intervalle:** Bei Intervallen, die nicht glatt in einen Tag passen (z. B. 7 Stunden), wandert die Uhrzeit von
  Tag zu Tag.
- **Ändern:** Nächster Lauf und Anker bleiben erhalten, solange Intervall und Start-Uhrzeit gleich bleiben. In der
  Klon-Verwaltung ändert **✎** beides.
- **Version:** Der Klon braucht dafür mindestens 0.9.30.

**So läuft ein Auftrag ab:**

1. **Auf dem Klon:** Die Aufträge liegen dauerhaft im Klon-Arbeitsverzeichnis `~/.config/claudia/clone/schedules.json`
   (0600; beim systemd-Dienst unter dessen Zustandsordner `/var/lib/<dienst>/.config/claudia/clone/`) und überstehen
   Neustarts. Der eingebaute Hintergrund-Scheduler prüft alle 20 s, ob ein Auftrag fällig ist, und führt ihn
   selbstständig im Ausführungsmodus (keine Gegenfragen) mit dem konfigurierten Modell des Klons aus (bzw. mit
   `model`). Ist der Klon gerade beschäftigt, folgt der Lauf beim nächsten Takt. Der nächste Lauf ist immer ein volles
   Intervall nach dem Start des vorigen.
2. **Outbox:** Jedes fertige Ergebnis (auch Fehler) landet als JSON-Datei in `clone/outbox/`. Abgeholte Ergebnisse
   werden als zugestellt markiert und nach `clone/outbox/delivered/` verschoben (die jüngsten 200 bleiben).
3. **Lieferung an die Mutter:** Die Desktop-CLAUDiA (Mutter) fragt alle 30 s im Hintergrund die Outbox aller
   verbundenen Klone ab – still: ist ein Klon gerade nicht verbunden, erscheint keine Fehlermeldung.
4. **Anzeige:** Jedes neue Ergebnis erscheint automatisch als neue Nachricht im eigenen Tab **`KLON · <klon-id>`**
   (z. B. `KLON · claudia-clone-v01`, wird bei Bedarf angelegt, ohne den angezeigten Tab zu wechseln), eingeleitet mit
   `[Klon <id> · <Name> · <Zeit>]`. Der Tab bekommt den Ungelesen-Punkt, und es kommt ein Desktop-Hinweis
   (`notify-send`, falls vorhanden). Danach quittiert die Mutter beim Klon.

**MCP-Werkzeuge auf dem Klon:** `clone_task_list`, `clone_task_add`, `clone_task_remove`, `clone_outbox`,
`clone_outbox_ack`. Anlegen/Entfernen läuft auf Headless-Klonen ohne GUI-Rückfrage, abschaltbar mit
`headless_admin=off`. Ältere Klone ohne diese Werkzeuge melden „ältere Build-Version“ und werden beim Abholen
übersprungen.

## 7. Eigene /slash-Befehle

Kurzbefehle (Makros) sind einfache Textdateien:

| Ort | Gilt für |
|---|---|
| `~/.config/claudia/commands/<name>.md` bzw. `.txt` | alle Projekte |
| `<Arbeitsordner>/.claudia/commands/<name>.md` bzw. `.txt` | nur dieses Projekt (hat Vorrang) |

- **Aufruf** im Eingabefeld: `/<name> [Zusatztext]`, z. B. `/review nur die Tests`.
- **Inhalt:** Der Dateiinhalt wird zur Aufgabe.
- **Platzhalter:** `{{input}}` wird durch den Zusatztext ersetzt. Ohne Zusatztext fällt eine Zeile, die nur aus dem
  Platzhalter (ggf. mit Beschriftung wie `Fokus: {{input}}`) besteht, weg. Hat die Vorlage keinen Platzhalter, wird der
  Zusatztext angehängt.
- **Namen:** Dateiname ohne Endung, Kleinbuchstaben, Ziffern, `-` und `_` (höchstens 40 Zeichen). Groß-/Kleinschreibung
  beim Aufruf ist egal.
- **Kurzbeschreibung:** Die erste Textzeile der Datei (ohne `#`) dient dafür in `/help` und in der Hilfe.
- **Unbekannter Befehl:** wird nicht gesendet („Unbekannter Befehl /… – /help zeigt alle Befehle“). Pfade wie
  `/etc/hosts anzeigen` gelten nicht als Befehl.
- **Nachvollziehbar:** Im Gespräch steht danach, welche Vorlage benutzt wurde
  (`Befehl /review → Vorlage ~/.config/claudia/commands/review.md`).

Beim allerersten Start (der Ordner `~/.config/claudia/commands/` existiert noch nicht) legt CLAUDiA drei Beispiele an:

| Befehl | Zweck |
|---|---|
| `/review [Fokus]` | Code-Review der offenen Änderungen (Fehler zuerst, mit Datei:Zeile), ohne etwas zu ändern |
| `/status [Zusatz]` | kurzer System- und Projektstatus (Rechner, Git, Jobs, MCP-Server, Klone) |
| `/git-summary [Zusatz]` | Zusammenfassung der letzten Commits und offenen Änderungen mit Vorschlag für eine Commit-Nachricht |

Gelöschte oder geänderte Beispiele werden nie wieder überschrieben. Eingebaut ist **`/help`**: listet alle Befehle im
Gespräch auf (auch `/hilfe`).

Beispiel für einen eigenen Befehl `~/.config/claudia/commands/deb.md`:

```text
# Debian-Paket neu bauen
Baue mit ./gradlew packageDeb --offline das Paket neu, prüfe es mit dpkg-deb -I und kopiere es nach {{input}}.
```

Aufruf: `/deb /mnt/bunker/`.

## 8. Eingebaute Hilfe

**„?“** oben rechts (Tooltip „Handbuch (F1)“) oder **F1** öffnet die Hilfe direkt im Abschnitt **Handbuch** über dem
Gespräch (`F1`, `Esc` oder „Fertig“ schließt).

Abschnitte:

- **Eigene /befehle** – live aus den Befehlsordnern (Projekt-Befehle markiert).
- **Tastenkürzel** – alle Kürzel mit Wirkung.
- **Werkzeuge der Schwester** – alle Werkzeuge mit Kurzbeschreibung, direkt aus der laufenden App.
- **MCP-Werkzeuge dieser Instanz (eingehend)** – was andere Programme über MCP aufrufen können.
- **Kommandozeile** – alle Optionen wie bei `claudia --help`.
- **Dateien & Orte**.
- **Handbuch** – dieses Dokument; die Einträge im Inhaltsverzeichnis sind anklickbar und springen zum Kapitel.

Das Suchfeld oben durchsucht alle Abschnitte und das Handbuch auf einmal.

## 9. Modelle und Kataloge

### Modellsuche

CLAUDiA sucht beim Start (und mit **↻** neben der Modell-Auswahl) automatisch nach Modellen:

1. **Lokal:** Ollama (`127.0.0.1:11434`) und LM Studio (`127.0.0.1:1234`). Lokale Coder-Modelle werden bevorzugt.
2. **FreeLLMAPI-Gateway** (Schalter „Lokales FreeLLMAPI erkennen“, Standard aus): `http://127.0.0.1:3001/v1` oder eine
   eigene Adresse (z. B. Mini-Server im LAN), optional mit Token `freellmapi-…`.
3. **OpenRouter:** der **vollständige Chat-Katalog** (Details unten).
4. **Anonym ohne Key:** OVHcloud AI Endpoints, LLM7.io, Kilo Code – CLAUDiA antwortet damit auch ganz ohne Key.
5. **Anbieter aus `providers.json` + Free-LLM-Katalog** (Details unten).
6. **Hugging Face Inference Providers** (`https://router.huggingface.co/v1`): Token `hf_…` unter ANBIETER oder als
   `HF_TOKEN`; Chat-Modelle über `GET /v1/models` (nur „live“), Standard-Auswahl Qwen2.5-Coder-32B, Llama-3.3-70B,
   Qwen3-Coder-480B, DeepSeek-V3.
7. **Eigener Endpunkt:** beliebige OpenAI-kompatible URL + optional Key + Modell(e) (Details unten).
8. **Lokale CLI-Programme** (Claude CLI, Codex, Gemini, eigene Skripte; Details unten).

### OpenRouter

Der Key kommt aus `OPENROUTER_API_KEY`, Shell-Dateien, einem `sk-or-v1-…` in `ANTHROPIC_AUTH_TOKEN` oder den
Einstellungen.

Geladen wird über `https://openrouter.ai/api/v1/models`: alle kostenlosen (`:free`) und alle kostenpflichtigen
Chat-/Tool-Modelle. Reine Bild-, Audio- und Embedding-Endpunkte fallen weg.

Das Modell-Menü oben zeigt **alle** geladenen Modelle (oft 400+), die kostenpflichtigen in der Gruppe „KOSTENPFLICHTIG“:
aktives Modell, angepinnte und bekannte Top-Modelle (z. B. `openai/gpt-4.1-mini`) zuerst, danach alphabetisch. Das
Suchfeld grenzt ein (z. B. „opus“, „grok“).

Eigene Modell-IDs ergänzt man wie bei jedem Anbieter über **„Modell-ID hinzufügen“** (siehe unten). Kostenpflichtige
Modelle werden nie automatisch als Ausweichmodell gewählt.

### Anbieter aus `providers.json`

Kein Online-Anbieter ist im Programmcode verdrahtet. Alle Standard-Quellen (OpenRouter, Groq, Mistral, Hugging Face,
Anthropic, OpenAI, Google Gemini, NVIDIA, Cerebras, Cohere, Z AI, die anonymen OVHcloud und LLM7) samt Basis-URL,
Key-Variablen, Modell-Auswahl und Katalog-Quellen stehen in der Datendatei `providers.json` (Repository-Root,
eingebettet im Paket). Beim ersten Start wird daraus `~/.config/claudia/providers.json` (Rechte 0600).

**Nachladen:** Beim Katalog-Refresh (Start mit freien Online-Quellen, ↻ nach Quellen-Änderung) und mit dem Knopf
**„Quellen von GitHub nachladen“** holt CLAUDiA die aktuelle Fassung von
`https://raw.githubusercontent.com/meshchosei/claudia/main/providers.json`.

- **Neu und aktualisiert:** Neue Standard-Quellen kommen dazu, unbearbeitete werden aktualisiert.
- **Unangetastet:** **Keys, bearbeitete, selbst angelegte und gelöschte Quellen sowie an/aus bleiben**.
- **Schutz:** Hat eine Quelle einen Key, wird ihre Basis-URL beim Nachladen nie auf einen anderen Host umgestellt.
- **Abschalten bzw. eigene Adresse:** `providers_url=off` bzw. `providers_url=https://…` in `config.properties`.

**Verwalten** unter *Einstellungen → Modelle & Katalog → ANBIETER*:

- **Schlüssel-Icon:** **Jede** Quelle hat es direkt hinter ihrem Namen (grün = API-Key hinterlegt, blass = kein Key;
  Klick öffnet das Key-Feld; anonyme Quellen ohne Key haben keines), z. B. „OpenAI 🔑 · 4 Modelle“.
- **Stift = Bearbeiten:** Name, Basis-URL, Key, optionale Modell-IDs; **Speichern** oder **Abbrechen**/`Esc` verwirft
  die Eingaben. Stift und Mülleimer sind die einzigen zwei, ruhigen Icons rechts in der Kopfzeile.
- **Mülleimer = Löschen:** mit Rückfrage.
- **Reihenfolge:** Die Anbieter stehen dauerhaft **alphabetisch (A → Z)** – An-/Ausschalten oder ein neuer Key ändern
  ihre Position nicht; lokale Quellen (Ollama, CLI-Programme) folgen fest darunter.
- **Modell-ID hinzufügen:** Aufgeklappt (Klick auf den Namen) hat jede Quelle die Zeile
  **„Modell-ID hinzufügen … [Hinzufügen]“**. Eine oder mehrere IDs (Komma) werden dauerhaft angepinnt (`pinned` in
  `providers.json`, bleiben auch beim Nachladen von GitHub), stehen im Modell-Menü oben und erscheinen auch, wenn
  `/models` sie nicht nennt; × entfernt sie wieder.
- **Wiederherstellen:** Gelöschte Standard-Quellen kommen erst über **„Gelöschte Standard-Quellen wiederherstellen“**
  zurück.

**Kostenpflichtig:** OpenAI und Anthropic (`"paid": true`) sind kostenpflichtig und nie automatisches Ausweichmodell. Anthropic nutzt die
OpenAI-kompatible Schnittstelle mit den Modellen aus der Datei (`"list_models": false`).

Zusätzlich lädt CLAUDiA die freien Listen awesome-freellm-apis und mnfst/awesome-free-llm-apis in dieselbe lokale Datei.

**Keys:** Jeder Anbieter mit Key wird automatisch genutzt. Er kommt aus:

- **Umgebung:** `GROQ_API_KEY`, `GEMINI_API_KEY`, `MISTRAL_API_KEY`, `NVIDIA_API_KEY`, `CEREBRAS_API_KEY`,
  `COHERE_API_KEY`, `ZAI_API_KEY`, allgemein `<ANBIETER>_API_KEY`
- **Shell-Dateien**
- **„Einstellungen → Modelle & Katalog → ANBIETER“** (`provider.<slug>.key`)

### Eigener Endpunkt

Mehrere Modell-IDs trennst du mit Komma. Bleibt das Modellfeld **leer oder steht dort `*`**, fragt CLAUDiA
`GET <basis-url>/models` mit dem Key (`Authorization: Bearer …`) ab. Übernommen werden alle angebotenen Modelle (ohne
Bild/Audio/Embedding). Liefert der Endpunkt keine Liste, kommt eine klare Meldung.

Wie jede Quelle hat er rechts in der Kopfzeile **Bearbeiten** · **Löschen**:

- **Bearbeiten:** öffnet das vorbelegte Formular (Name, Basis-URL, Modelle; Key-Feld leer = Key bleibt, „Gespeicherten
  Key entfernen“ löscht ihn). Die interne Kennung (`custom-…`) bleibt gleich, damit Key und gespeichertes Modell weiter
  passen.
- **Löschen:** entfernt den Endpunkt nach einer Rückfrage dauerhaft aus `providers.json`, seinen Key aus
  `config.properties` und seine Modelle sofort aus dem Modell-Menü.

### Lokale CLI-Programme

Sie werden in `~/.config/claudia/cli_backends.txt` eingetragen: je Zeile `Name | Modelle | Befehl` mit Platzhaltern
`{model}`, `{prompt}`, `{dir}`.

Mit einem CLI-Modell führt das Programm Werkzeuge selbst aus – CLAUDiAs Freigaben gelten dann nicht (CLAUDiA weist beim
Umschalten darauf hin).

**Live-Fortschritt (ab 0.9.17):** `claude -p` läuft standardmäßig mit `--output-format stream-json --verbose`. Jeder
Werkzeugschritt erscheint live in der Statusanzeige des Tabs (`▸ CLI · Read App.kt`, `▸ CLI · Bash ./gradlew test`),
die Antwort ist der `result`-Text (Fallback: normaler Text).

Der Schalter „Live-Fortschritt für claude-CLI“ unter den CLI-Backends bzw. `cli_live_progress=false` in
`config.properties` bringt die ruhige Anzeige wie bisher. Andere CLIs bleiben ruhig.

### Katalog und Auswahl

**Katalog-Quellen** (`~/.config/claudia/catalog_sources.txt`): je Zeile `status <url>`, `readme <url>`,
`data-json <url>` oder `file:///…`; `#` schaltet ab. Offline arbeitet CLAUDiA mit Cache und eingebauten Anbietern weiter.

**Modell-Dropdown:** gruppiert nach

1. Lokal
2. Lokales Gateway
3. CLI-Programme
4. Kostenlos mit Key (Tools & Coding)
5. Anonym
6. Weitere kostenlose
7. kostenpflichtig
8. Nicht erreichbar (★)

Kennzeichen sind `Tools`, `Coding`, `Reasoning`, `Vision` und der Kontext (`128K`, `1M`). Die Wahl wird gemerkt.

### Lesezeichen und Lokal-Router (3 Stufen)

**Bedienung:**

- **Kurzer Klick** auf ein Modell wählt es aus (Router aus).
- **Langes Drücken** (ca. 0,8 s halten) oder **Rechtsklick** öffnet direkt an der Zeile kleine Schalter.
- **★/☆** markiert einen Favoriten.
- **`1`** (Alltag), **`2`** (Coding), **`3`** (Eskalation) sind die Bauhaus-Badges: Ein Klick weist die Stufe zu, ein
  zweiter hebt sie wieder auf.

**Reihenfolge:** Belegte Stufen stehen ganz oben (`1 → 2 → 3`), danach die Favoriten, dann die übrigen Gruppen. Vergebene
Badges bleiben dezent sichtbar.

**Router scharf schalten:** Sobald eine Stufe belegt ist, schaltet der Umschalter `aktiv` / `aus` rechts in der
Überschrift `LOKAL-ROUTER · STUFEN` (Text vor dem Status-Kästchen: grün = an, schwarz = aus) den Router mit einem Klick
scharf. CLAUDiA wechselt dann je Schritt selbst: Code/Build/Test → Stufe 2, zweimal fehlgeschlagen oder Rate-Limit →
Stufe 3. Gespeichert wird in `config.properties` (`favorite_models`, `router_*`).

**Ab 0.9.19:** Ein Modell belegt nie mehr als eine Stufe – ein Klick auf eine andere Stufe verschiebt es dorthin (eine
dort vorher eingetragene Auswahl wird ersetzt); ein zweiter Klick auf dieselbe Stufe hebt sie auf. Der Umschalter
`aktiv` / `aus` gilt **pro Chat-Tab** (wie das gewählte Modell) und bleibt über Tab-Wechsel und Neustarts erhalten
(`tabs.json`); ein neuer Tab startet mit `aus`.

**Ab 0.9.21:** Bei aktivem Router nennt die Modell-Leiste oben `Lokal-Router → Modell`: das Modell auf Stufe 1 (ist sie
leer, das der ersten belegten Stufe 2 oder 3), während und nach einem Auftrag das zuletzt genutzte Stufen-Modell. Eine
Änderung der Stufen wirkt sofort. Ist die gerade fällige Stufe leer, geht die Anfrage an dieses Router-Ziel.

**Ab 0.9.22:** Ob Bildanhänge mitgehen, richtet sich nach dem Stufen-Modell, das die Anfrage bekommt (auch nach einer
Eskalation), nicht nach dem Einzelmodell des Tabs. Kann es keine Bilder, steht ein Hinweis im Verlauf.

**Ab 0.9.23:** Weicht eine Anfrage bei Rate-Limit oder Serverfehler auf ein Modell ohne Bildverarbeitung aus (auch wenn
dieses Ausweichmodell danach für weitere Schritte gemerkt bleibt), gehen die Bildanhänge nicht mit. Sie werden vor dem
Senden entfernt, und im Verlauf steht einmal pro Anfrage ein kurzer Hinweis, statt das Bild an ein Textmodell zu
schicken.

### Ausweichen, Erreichbarkeit und Ausschlüsse

**Ausweichen:** Bei HTTP 429 (und 401/403 eines „anonymen“ Modells) weicht CLAUDiA sofort auf das nächste kostenlose,
möglichst Tool-fähige Modell aus – anbieterübergreifend. Nennt ein Anbieter eine kurze Wartezeit, wird notfalls einmal
gewartet. Lokale und kostenpflichtige Modelle weichen nie aus.

**Erreichbarkeits-Check (3 Strikes → ★):** Intervall Aus/7/14/30 Tage oder „Jetzt prüfen“. Nach 3 echten Ausfällen in
Folge (404, 410, keine Verbindung, nicht mehr gelistet; nicht 429) wandert ein Modell nach unten in „Nicht erreichbar“.
Es wird dann weder vorgewählt noch als Ausweichmodell genutzt – bis es wieder antwortet (`model_health.json`).

**Modelle je Anbieter:** Die aufgeklappte Liste ist alphabetisch (A–Z); ein Klick auf den Modellnamen übernimmt es
sofort als aktives LLM oben. Das Modell-Menü oben merkt sich seine Position und öffnet beim aktiven Modell.

**Modelle ausschließen:** Klick auf einen Anbieternamen klappt seine Modelle auf (`▸`/`▾`, „14 Modelle · 2
ausgeschlossen“) mit Kennzeichen `Tools`, `Vision`, Kontext, `Anonym` bzw. `★ Nicht erreichbar` und dem Schalter
**Aktiv ↔ Ausgeschlossen**. Ausgeschlossene Modelle fehlen im Dropdown und sind nie Ausweichmodell
(`~/.config/claudia/excluded_models.txt`).

**Kleine lokale Modelle** liefern Werkzeugaufrufe oft als Text: Ein JSON `{"name": …, "arguments": …}` (auch in
```` ```json ```` oder `<tool_call>`) wird wie ein echter Aufruf ausgeführt – mit derselben Freigabe-Prüfung.

### Serverstandorte und Datenverarbeitung

Bei einem Cloud-Modell verlassen deine Eingaben den Rechner – mitsamt Verlauf, Gedächtnis, gelesenen Dateiinhalten und
Befehlsausgaben. Ist bei einem Nachrichtenkanal die KI-Auto-Antwort an, gilt das auch für eingehende Nachrichten.

| Anbieter (Beispiele) | Wo verarbeitet wird |
|---|---|
| **Anthropic (Claude), OpenAI** | überwiegend USA |
| **DeepSeek, Qwen** (beim Hersteller selbst) | überwiegend China |
| **Mistral** | überwiegend Europa |
| **OpenRouter, FreeLLMAPI** (auch als lokales Gateway) | je nach Routing |
| **Ollama, Lemonade** auf diesem Rechner | vollständig auf deinem System (außer Cloud-Modellen in Ollama) |

Entscheidend ist, wer das Modell betreibt, nicht wer es entwickelt hat. Gib keine ungeschützten sensiblen,
vertraulichen oder personenbezogenen Daten und keine fremden Chat-Inhalte ohne Einwilligung an externe Modelle und
prüfe vorher die Datenschutzbedingungen des Anbieters. Mehr dazu in [`DATENSCHUTZ.md`](DATENSCHUTZ.md).

**In English:** with cloud models, your input (and, with AI auto-reply on, incoming channel messages) is processed on
external servers, mostly in the USA, China or Europe. Only purely local backends keep it on your system.

Do not send unprotected sensitive data, or other people's messages without consent, and check the provider's terms. See
[`PRIVACY.md`](PRIVACY.md).

## 10. Werkzeuge der Schwester

| Werkzeug | Zweck |
|---|---|
| `list_dir`, `read_file`, `search_files` | Dateien ansehen und durchsuchen |
| `write_file`, `edit_file` | Dateien anlegen bzw. gezielt ändern (mit Freigabe-Regeln) |
| `run_shell` | lokale Befehle ausführen (lesende direkt, andere nach Regeln aus Kapitel 13; Zeitlimit 5 Minuten) |
| `git_status`, `git_diff`, `git_log` | Git lesen |
| `fetch_url` | öffentliche Web-Seiten, Dokus und GitHub-Dateien als Lesetext (Kapitel 11) |
| `mcp_list_tools`, `mcp_call` | Werkzeuge externer MCP-Server auflisten und aufrufen |
| `mcp_add_server` | externen MCP-Server per URL + Token einbinden (nach Bestätigung) |
| `mcp_watch` | lesendes MCP-Werkzeug über Zeit beobachten (Hintergrundjob, siehe unten) |
| `analyze` | Python-Snippet zur Auswertung in einer Sandbox (bubblewrap: kein Netz, nur Scratch beschreibbar) |
| `job_status`, `job_cancel` | Hintergrundjobs abfragen bzw. abbrechen |
| `list_available_models`, `query_model` | eigene Modelle auflisten bzw. einem Modell direkt eine kurze Frage stellen |
| `remember_fact`, `forget_fact` | Gedächtnis pflegen (Kapitel 12) |
| `search_history` | im Sitzungsarchiv suchen |
| `delegate_task`, `delegate_result` | Teilauftrag an einen freien Klon geben bzw. Ergebnis abholen |
| `clone_admin` | Klon administrieren (Status, Befehl, Beenden – nach Freigabe; nur Mutter) |
| `schedule_task` | wiederkehrende Aufträge auf einem Klon (`list`, `add`, `update`, `remove`; Ergebnisse kommen automatisch in den Tab `KLON · <id>`; nur Mutter) |

**`mcp_watch` im Detail:**

- **Dauer:** z. B. 15 Min alle 30 s; `duration_min: 0` = dauerhaft bis zum Stopp.
- **Neustart:** Aktive Beobachtungen stehen in `watches.json` und laufen nach einem Neustart von CLAUDiA – auch
  `--headless` – automatisch weiter (in dieselbe Ergebnisdatei, ohne doppelte Einträge).
- **Ende:** bis sie enden oder mit `job_cancel` gestoppt werden.

Hilfsdateien legt die Schwester im Scratch-Ordner `~/.cache/claudia/scratch` ab (lesen und schreiben ohne Rückfrage),
nie im Arbeitsordner.

## 11. Web-Abruf mit fetch_url

`fetch_url(url, maxChars?)` liest öffentliche HTTP/HTTPS-Seiten als reinen Text – Dokumentationen, Links aus dem
Gespräch, GitHub-Seiten.

- **HTML wird bereinigt:** Skripte, Styles, SVG, Kommentare und Kopfbereich fallen weg. Absätze, Überschriften, Listen
  (`- `) und Tabellen (`a | b`) bleiben als Zeilen erhalten, Entities (`&amp;`, `&nbsp;`, `&#8364;` …) werden dekodiert.
- **Andere Formate:** Text, Markdown und JSON kommen unverändert. Bilder und andere Binärdaten werden abgelehnt.
- **Ergebnis:** Kopf `URL: … · HTTP 200`, `Titel: …`, danach der Text.
- **GitHub:** `github.com/<o>/<r>/blob/<ref>/<pfad>` wird automatisch als Rohdatei (`raw.githubusercontent.com`)
  gelesen.
- **Grenzen:** Timeout 15 s, höchstens 5 Weiterleitungen.
- **Kürzung:** Standard 20 000 Zeichen (`maxChars` 500–100 000), an einer Zeilen- oder Wortgrenze, mit Hinweis
  „… gekürzt: n von m Zeichen“.

**Schutz des eigenen Netzes:**

- Nur `http`/`https`, keine Zugangsdaten in der URL, keine lokalen Namen (`localhost`, `*.local`, `*.lan`, Namen ohne
  Punkt).
- Jede Adresse, zu der der Host auflöst, muss öffentlich sein.
- Gesperrt sind `127.0.0.0/8`, `::1`, `10/8`, `172.16/12`, `192.168/16`, `169.254/16` (inkl. Cloud-Metadaten),
  `100.64/10`, `0.0.0.0`, `fc00::/7`, `fe80::/10`, Multicast und IPv4-gemappte Varianten.
- Jede Weiterleitung wird erneut geprüft; ein lokales Ziel wird nie angefragt.

**Schritt-Limit:** Eine Aufgabe darf standardmäßig bis zu 80 Werkzeug-Schritte machen (Einstellungen → Sicherheit: 30,
50, 80, 120, 200); danach fragt CLAUDiA („weiter“ setzt fort).

**Freigabe:** einmal je Host („Web-Seite abrufen: …“), mit „Für diese Aufgabe erlauben“ für weitere Seiten desselben
Hosts. Grund: Auch eine Lese-URL kann Daten nach außen tragen. Headless-Klone lehnen den Abruf ab (niemand kann
freigeben).

## 12. Gedächtnis (memory.md, Kontext, Archiv)

1. **Kurz-Gedächtnis:** `~/.config/claudia/memory.md` (global) und `<Arbeitsordner>/.claudia/memory.md` (Projekt), je
   höchstens 40 kurze Stichpunkte (`- Fakt`); die ältesten fallen weg, Geheimnisse werden geschwärzt. Beide stehen
   kompakt im System-Prompt. Die Schwester pflegt sie mit `remember_fact(scope, fact)` (`project`/`global`) und
   `forget_fact(query)`; von Hand über „Einstellungen → Profile & Sitzungen“ im großen Editor.
2. **Gleitendes Kontextfenster:** Ans Modell gehen die letzten 8 Nachrichten im Volltext; frühere Aufträge werden ohne
   zusätzlichen LLM-Aufruf zu höchstens 5 Zeilen verdichtet. Bei langen Werkzeug-Ketten bleiben im laufenden Auftrag nur
   die letzten 2 Werkzeug-Ergebnisse vollständig. Ältere werden auf die wichtigsten Zeilen gekürzt (Anfang,
   Fehler-/Warn- und Ergebniszeilen, Ende; höchstens 1 500 Zeichen) – das Modell bleibt auch nach vielen
   Bau-/Test-Runden schnell.
3. **Sitzungsarchiv:** abgeschlossene Sitzungen als JSON-Lines unter `~/.local/share/claudia/history/` (0600,
   geschwärzt, höchstens 500); `search_history(query)` sucht darin.

## 13. Sicherheit und Freigaben

CLAUDiA fragt selbst, wenn eine Aktion eine Freigabe braucht – die Schwester soll im Chat nicht um Erlaubnis bitten.

### Was braucht eine Freigabe?

| Aktion | Freigabe |
|---|---|
| **Lesen:** Arbeitsordner und `~`, Git, lesende Shell-Befehle, `list_available_models`, `query_model`, `search_history`, Gedächtnis, lesende MCP-Werkzeuge | direkt |
| **Beobachten und Auswerten:** `mcp_watch` auf lesende Werkzeuge, `analyze` in der Sandbox, Scratch-Ordner | direkt |
| **Web:** `fetch_url` | einmal je Host, für die Aufgabe freigebbar; private Ziele gesperrt |
| **Automatik an** (Standard): siehe Liste unten | direkt |
| **Login-/Autostart-Dateien** (Datei-Werkzeuge) | Bestätigung |
| **Kritisches:** siehe Liste unten | Bestätigung bei jedem Aufruf (rot) |
| **Sensible Pfade:** `~/.ssh`, `~/.gnupg`, `.env`, Keystores, Token-Dateien | Bestätigung (rot) |
| **Automatik aus:** Schreiben, nicht lesende Shell-Befehle, nicht lesende MCP-Werkzeuge | Bestätigung mit Vorschau |
| **Zerstörerisch:** `rm -rf /`, `mkfs`, `dd of=/dev/…`, `curl … \| sh`, `shutdown` | gesperrt |

**Direkt bei eingeschalteter Automatik:**

- **Dateien:** `write_file`/`edit_file` im Arbeitsordner und unter `~`.
- **Shell:** Befehle einschließlich Verkettungen, `git`/`gh` (auch `push --force`, `reset --hard`), `rm -rf` im
  Arbeitsordner, `ssh`/`scp`, `source`.
- **Lesen von Systempfaden:** `/usr/lib/jvm`, `/etc/os-release`, `/dev/ttyUSB0`.

**Kritisch, Bestätigung bei jedem Aufruf:**

- **Rechte erhöhen:** `sudo`, `su`, `pkexec`, `doas`.
- **Schreiben in Systemordner** (`/etc`, `/boot`, `/usr`, `/opt`, `/var`, `/dev` …): per Umleitung, `tee`,
  `cp`/`mv`/`install`-Ziel, `rm`/`touch`/`mkdir`/`chmod`, `sed -i`, `dd of=`, `tar -C`, `unzip -d`,
  `find -delete/-exec` oder nach `cd` in einen Systemordner.
- **Datenträger:** `fdisk`, `parted`, `wipefs`, `cryptsetup`.
- **Außerhalb des Arbeitsbereichs:** rekursives Löschen außerhalb des Arbeitsordners (`rm -rf ~/Fotos`); Dateien
  außerhalb von `~` und Arbeitsordner schreiben (Datei-Werkzeuge).
- **Geräte:** schreibende Geräte-MCP-Werkzeuge (`set_…`, `send_…`, `flash_…`).

### Freigeben und Automatik

- **„Für diese Aufgabe erlauben“** gilt bis zum nächsten Prompt für gleichartige Aktionen – nie für kritische Aktionen,
  `sudo`, Shells, `rm`, `curl`, Umleitungen in Dateien oder `$(…)`.
- **„Im Nutzerverzeichnis automatisch erlauben“** (`auto_allow_home`, Standard an): Schalter unter „Einstellungen →
  Sicherheit“; in einem Systemordner als Arbeitsordner gilt er nicht.
- **Ohne Dialog mit diesem Schalter:** **Webseiten abrufen** (`fetch_url`, nur öffentliche Adressen – lokale/private
  bleiben gesperrt). System-Info wie `free`, `df`, `uname`, `uptime`, `ps`, `ss -tuln` ist rein lesend und läuft immer
  ohne Dialog (`ss -K` nicht).
- **Rote Regeln** (sudo, Schreiben außerhalb von ~, `rm -rf`, Schlüsseldateien, ssh/scp, Dienste ändern) bleiben
  unverändert.

### Klone und Dienste

**Klon-Arbeitsordner unter `/var/lib`:** Läuft CLAUDiA als Dienst und liegt ihr eigener Arbeitsordner unter
`/var/lib/claudia-headless` oder `/var/lib/claudia-clone-<name>`, gilt genau dieser Ordner samt Unterordnern nicht als
Systemordner. `read_file`, `write_file` und Shell-Befehle laufen dort wie im Nutzer-Workspace.

Geschützt bleiben `/etc`, `/usr`, `/boot`, `/root`, `/var/log`, andere Ordner unter `/var/lib` und die
Klon-Konfiguration mit Keys (`.config/claudia/…`).

**Schleifenbremse:** Wird derselbe Werkzeugaufruf zweimal mit derselben Meldung gesperrt oder abgelehnt, bricht der
Agent mit einer klaren Begründung ab, statt bis zum Schritt-Limit (80) weiterzuprobieren.

**Headless-Klone** lehnen alles mit Freigabepflicht ab (niemand am Gerät) – **außer den Admin-Werkzeugen der
Admin-Tabs**:

- **Ohne Rückfrage** auf `--headless`-Instanzen (im Verlauf vermerkt): `clone_services` (Liste und start/stop/restart),
  `clone_logs`, `clone_read_file`, `clone_set_model`, `clone_set_provider_key`, `clone_delete_provider_key`.
- **Lesende Werkzeuge** wie `clone_status`, `clone_get_models`, `clone_get_provider_status`, `clone_refresh_models`
  brauchen ohnehin keine.
- **Weiterhin gesperrt:** `clone_exec`, `clone_write_file`, `clone_control`, `clone_shutdown`.
- **Abschalten** mit `headless_admin=off` in der Konfiguration.

**Achtung** zusammen mit `--no-auth`: Dann darf jedes Gerät im privaten LAN Dienste neu starten, Logs und Dateien lesen
und Anbieter-Keys setzen. Schlüssel-, Token- und Zugangsdateien (`.env`, `~/.ssh`, `config.properties`, `keys.json` …)
liest `clone_read_file` auf Headless-Klonen nie ohne Freigabe am Gerät.

### Schutz von Keys und Befehlen

- **Keys und Tokens** erscheinen nie im Klartext in Anzeigen, Verlauf oder MCP-Antworten. Auch die Ausgabe von
  `run_shell` (z. B. `env`) wird geschwärzt, bevor sie ans Modell geht.
- **Dateirechte:** `config.properties` (direkt mit 0600 angelegt), `secure_clones.json` und `remotes.json` sind nur für
  dich lesbar (0600).
- **Schlüssel-/Token-Dateien:** `run_shell`-Befehle, die sie ansprechen, fragen immer kritisch nach – auch rein lesende
  wie `cat`, `grep`, `head`.
- **Relative Pfade:** `../`-Pfade, die aus Arbeitsordner und `~` herausführen, gelten wie absolute Systempfade.

**`run_shell` mit Automatik (seit 0.9.4):** Rückfragen gibt es nur noch bei echten System-Gefahren (rote Zeile oben).

Früher fragte jede bloße *Erwähnung* eines Systempfads kritisch nach – auch reines Lesen wie
`JAVA_HOME=/usr/lib/jvm/… ./gradlew build` oder `esptool.py --port /dev/ttyUSB0 …`. Kritische Rückfragen sind nie „für
diese Aufgabe“ freigebbar; deshalb kam bei jedem Folgeaufruf erneut ein Dialog.

Jetzt zählen nur echte Schreibziele. Commit-Nachrichten und PR-Texte (`-m`, `--message`, `--title`, `--body`, `--notes`,
auch `"$(cat <<'EOF' … EOF)"`) gelten als Text, nicht als Befehl. Schlüssel-/Token-Dateien fragen weiter (sonst ginge
ihr Inhalt ans Modell). Gesperrt bleibt `rm -rf /`, `mkfs`, `dd of=/dev/…`, `curl … | sh`, `shutdown`.

### Zeitlimit, Web und Netzwerk

- **Zeitlimit** je `run_shell`-Aufruf: **300 s** (5 Minuten), danach wird der Befehl samt Kindprozessen beendet – genug
  für Gradle-, Test- und Firmware-Builds. Noch längere Läufe im Hintergrund starten (`nohup … &`) und das Log lesen.
- **Web-Abfragen** (Seiten, APIs, Wetter) laufen über `fetch_url`, nicht über `curl`/`wget`. `fetch_url` sperrt lokale
  und private Adressen sowie Cloud-Metadaten (`169.254.169.254`, auch über NAT64/6to4-IPv6), auch nach
  Weiterleitungen.
- **Eingehender MCP-Server:** nimmt nur Anfragen mit Bearer-Token an (Vergleich in konstanter Zeit), weist fremde
  Origins ab, lehnt Anfragen über 16 MB ab (413) und sperrt einen Absender nach 20 falschen Tokens in 10 Minuten
  vorübergehend.
- **systemd-Dienste** (Headless und Klone): laufen als eigener Nutzer mit `NoNewPrivileges`, `ProtectSystem=full`,
  `ProtectHome`, `PrivateTmp`, Kernel-/Cgroup-Schutz und ohne SUID.

## 14. MCP – eingehend und extern

### Eingehend

**Eingehend:** CLAUDiA ist MCP-Server unter `http://127.0.0.1:47920/mcp` (bzw. dem nächsten freien Port bis 47929) mit
Bearer-Token – für Claude Code, Codex, Cursor, eigene Skripte oder andere CLAUDiAs.

„Einstellungen → MCP & Vernetzung → MCP-SERVER (EINGEHEND)“ zeigt URL und Token und kopiert eine
`mcpServers`-JSON-Konfiguration. Claude Code:

```bash
claude mcp add --transport http claudia http://127.0.0.1:47920/mcp --header "Authorization: Bearer <token>"
```

**An/Aus:** In derselben Karte schaltet **Eigener MCP-Server aktiv** den Server ab (`mcp.server.enabled=false`; Standard
`true`).

- Er fährt sofort herunter und gibt den Port frei; beim Einschalten startet er wieder.
- Die Seitenleiste zeigt dann **Aus** mit grauem Punkt, auch `--headless` beachtet die Einstellung.
- Solange er aus ist, erreichen Claude Code, andere Programme und andere CLAUDiA-Instanzen diese Instanz nicht.
- Abgesicherte Klone sind nur über den Server erreichbar und haben deshalb keinen Schalter.

Ist der eigene Server aus **und** kein externer Server eingetragen (auch kein pausierter), blendet die rechte
Seitenleiste den MCP-Block aus. Die Verwaltung bleibt über **Einstellungen → MCP & Vernetzung** erreichbar.

| MCP-Werkzeug | Zweck |
|---|---|
| `get_claudia_status` | Status, Modell, Arbeitsordner |
| `get_claudia_history` | Verlauf (Geheimnisse geschwärzt) |
| `post_claudia_review` | Hinweis/Review an CLAUDiA senden (Karte „Externe Hinweise“, per Klick übergeben) |
| `claudia_hello` | Handshake zwischen CLAUDiA-Instanzen |
| `delegate_task`, `delegate_result` | Teilauftrag annehmen bzw. Ergebnis liefern |
| `claudia_take_mother` | Mutter-Rolle übergeben (nur Oberflächen) |
| `clone_status`, `clone_exec`, `clone_shutdown`, `clone_services`, `clone_logs`, `clone_read_file`, `clone_write_file`, `clone_control`, `clone_get_models`, `clone_set_model` | Fern-Administration (Kapitel 16) |

### Extern

**Extern:** Alle externen MCP-Server stehen in `config.properties` (`mcp.server.<name>.url`, `mcp.server.<name>.token`)
und werden unter „Einstellungen → MCP & Vernetzung → MCP-SERVER (EXTERN)“ verwaltet:

- **+ MCP-Server (URL & Token):** Name, URL, Token, **Testen**, **Speichern**.
- **Bearbeiten und Löschen:** hat jeder Eintrag; Löschen fragt nach und entfernt URL und Token dauerhaft.
- **Aktiv:** pausiert einen Server, ohne ihn zu löschen (`mcp.server.<name>.enabled=false`). URL und Token bleiben, es
  wird nicht verbunden und kein Werkzeug aufgerufen. Eine laufende befristete Beobachtung (`mcp_watch`) auf diesem
  Server bricht nach fünf Fehlern in Folge ab.
- **Kein Server ist fest eingebaut.** meshchōsei (`http://127.0.0.1:47913/mcp`) wird nur beim allerersten Start einmal
  als Vorlage eingetragen; danach steht `mcp_defaults_initialized=true` in `config.properties` und ein gelöschter
  Server kommt nie wieder. Bei meshchōsei hilft „Token aus meshchōsei übernehmen“.
- **Status je Server:** verbunden (mit Werkzeuganzahl), Token nötig, nicht erreichbar, Aus.
- **Selbst einbinden:** Die Schwester kann das mit `mcp_add_server` (gespeichert nur bei erfolgreicher Verbindung, nach
  Bestätigung) und nutzt die Server über `mcp_list_tools`, `mcp_call` und `mcp_watch`.

## 15. Mutter, Schwestern und Klone

### Rollen

**Rollen:** Die erste Oberfläche hält `~/.local/state/claudia/mother.lock` und ist **Mutter**. Jede weitere Oberfläche
startet als **Schwester** (ohne Admin-Rechte, Hinweis „Nur die aktive Mutter-Instanz hat Admin-Rechte“),
Headless-Instanzen sind **Klone**. Im LAN-Team kündigt jede Instanz ihre Rolle signiert an.

- **Übergabe:** Beim Schließen der Mutter erscheint der Dialog **MUTTER-ROLLE ÜBERTRAGEN**: Schwester wählen und
  **Übertragen & beenden**, **Ohne Übergabe beenden** (die nächste gestartete Instanz wird Mutter) oder **Abbrechen**.
  Eine Schwester kann die freie Rolle auch selbst übernehmen.
- **Sauberes Abmelden:** Sperre, Instanz-Eintrag und LAN-Eintrag werden beim Beenden entfernt – keine Geist-Klone.
- **Nur die Mutter** baut, trägt ein, bearbeitet, löscht und administriert Klone.

### Ports

| Bereich | Verwendung |
|---|---|
| **TCP 47920..47929** | Mutter und weitere Oberflächen (MCP) |
| **TCP 47930..47949** | lokal gebaute abgesicherte Klone (bzw. Ausweich-Ports bei `--port`) |
| **TCP 47950+** | lokale Enden der SSH-Tunnel zu Server-Klonen |
| **UDP 47930** | LAN-Discovery (Broadcast; anderes Protokoll, kein Konflikt mit TCP 47930) |

**Auf einem Rechner** tragen sich Instanzen mit Port und Token in `~/.config/claudia/instances/` ein und begrüßen sich
per `claudia_hello`. Größere Teilaufgaben gibt die Schwester mit `delegate_task` an einen freien Klon.

### Arbeitsteilung mit `delegate_task`

**Klone ansprechen:**

- Über **Instanz-ID, Anzeigename, Hostname** – auch ohne Klammerzusatz (`claudia-clone-vserver` statt
  `claudia-clone-vserver (SSH-Tunnel)`).
- Über einen **eindeutigen Namensteil** ab 3 Zeichen (`vserver`, `bunker`), jeweils ohne Groß-/Kleinschreibung; ein
  exakter Treffer geht immer vor. Passt ein Teil auf mehrere Klone, nennt CLAUDiA die Kandidaten statt zu raten.
- Das gilt für `delegate_task` (`instance`, mehrere parallel mit `instances` oder „alle“) und `clone_admin` (auch
  `action=models` und `action=set_model`).

**Keys & Modell von Mutter übernehmen** (Admin-Tab 4, unter „Anbieter & Keys auf dem Klon“): Ein Klick überträgt
**alle** auf der Mutter hinterlegten Anbieter-Keys.

- **Eingebaute Anbieter:** OpenRouter, Groq, Mistral, Hugging Face, Gemini …
- **Anbieter aus Katalog-Quellen:** z. B. Anthropic, OpenAI; der Klon legt sie mit URL und Modellen als eigenen Endpunkt
  an, falls er sie nicht kennt.
- **Alle eigenen Endpunkte:** mit Name, Basis-URL, Key und vollständiger Modellliste.

Keys kommen aus der Konfiguration, sonst aus Umgebungsvariablen. Danach lädt der Klon seinen Modellkatalog einmal neu.
Ist „auch Modell der Mutter setzen“ angehakt, wird das aktive Modell der Mutter zum aktiven, gespeicherten
Standard-Modell des Klons (nicht bei CLI-Modellen; gleiche Modell-ID bei mehreren Anbietern wird über den Anbieter
aufgelöst).

Die Anzeige „AKTIVES LLM“ aktualisiert sich sofort; im Verlauf steht, welche Keys übertragen wurden, welche Anbieter auf
dem Klon aktiv sind und welches Modell gilt. Lehnt der Klon Schreibzugriffe ab (z. B. `--no-auth` mit
`headless_admin=off` oder keine Freigabe am Gerät), bricht die Übernahme mit einem klaren Hinweis ab. Keys erscheinen
nie im Klartext.

### Modell des Klons

- **Aktives LLM des Klons** („AKTIVES LLM“, ab 0.9.23 als Textanzeige): zeigt Modell, Anbieter und Fähigkeiten (Vision,
  Tools, Kontext) des Klons. Darunter prüft CLAUDiA automatisch, ob das Modell antwortet: „✓ antwortet · 1,2 s“ bzw.
  die kurze Fehlermeldung. Die Prüfung läuft beim Öffnen und nach jedem Modellwechsel; sie schickt einen winzigen
  Prompt direkt an das Modell (ohne Ausweichen). Ein Auswahl-Dropdown gibt es hier nicht mehr – das Modell wählt man in
  der **Hauptauswahl oben**.
- **Hauptauswahl steuert den Klon** (ab 0.9.23): Solange das Klon-Admin-Overlay offen ist und der Klon verbunden, zeigt
  die Kopfzeile das LLM des Klons („Klon … → Modell“) und ein Klick auf ein Modell setzt es sofort auf dem Klon. Das
  Menü öffnet am aktiven Klon-Modell. Wählbar ist, was der Klon meldet. Stark gedimmt und nicht klickbar (ab 0.9.24 ohne
  Zusatztext) stehen lokale Server (Ollama, LM Studio, FreeLLMAPI), CLI-Programme dieser CLAUDiA und Modelle, die der
  Klon nicht meldet. Ohne offenes Overlay bleibt die Auswahl wie gewohnt die der Mutter.
- **Filter „Nur wählbare“** (ab 0.9.24): Gibt es im Klon-Modus nicht wählbare Modelle, steht neben dem Suchfeld der
  Modell-Auswahl ein Filter-Schalter. Eingeschaltet verschwinden die gedimmten Einträge ganz; ausgeschaltet stehen sie
  wieder gedimmt in der Liste. Der Zustand wird gemerkt (`clone_only_usable`). Ab 0.9.26 ist der Schalter ein
  rahmenloses Augen-Symbol ohne Farbfläche (Vordergrundfarbe = an, ausgegraut = aus) mit Tooltip „Nur wählbare Modelle
  anzeigen (Alt+W)“; bei geöffneter Modell-Auswahl schaltet auch **`Alt+W`** um.
- **Modell-Auswahl des Klons** (bis 0.9.22, ab 0.9.22 mit fester Höchsthöhe, Bildlaufleiste und Suchfeld): Das frühere
  Dropdown im Klon-Admin ist mit 0.9.23 entfallen – die Hauptauswahl übernimmt diese Aufgabe.

### Ablauf eines Teilauftrags

- **Wartezeit:** `delegate_task` wartet standardmäßig **60 s** (`wait_seconds`, höchstens 900). Ist der Klon dann nicht
  fertig, kommt die task_id zurück (`delegate_result`).
- **Anbieterfehler:** Auf dem Klon endet ein Teilauftrag (HTTP 401/403 = Key/Anmeldung, 5xx = Anbieter gestört) sofort
  mit klarer Meldung („Teilauftrag abgebrochen auf … Bitte anderes Modell oder anderen Klon wählen“).
- **Hänger:** Eine hängende Modell-Anfrage im Teilauftrag wird nach 120 s abgebrochen (HTTP 504). Hängt ein Klon noch an
  einem alten Teilauftrag (seit ≥ 60 s ohne Fortschritt), bricht er ihn beim nächsten `delegate_task` sauber ab (alter
  Auftrag: „abgelöst …“) und führt den neuen sofort aus – statt dauerhaft `busy`.
- **Modellwahl:** Im Handshake meldet jeder Klon Hostname und Modellkatalog. Die Mutter kennt so je Klon instance_id,
  Name, Host, Standard-Modell und verfügbare Modelle und wählt je Aufgabe selbst ein passendes Modell (`model`). Der
  Klon nutzt es nur für diesen Auftrag, sein Standard-Modell bleibt; bei HTTP 429 weicht er wie gewohnt aus.
- **Offline gemeldet:** Fehlt ein Klon in der Liste, pingt die Mutter ihn vor dem Auftrag live an und verbindet neu –
  ohne Rückfrage.
- **Ausführungsmodus:** Der Klon arbeitet strikt nur diesen Auftrag ab, auf seinem eigenen Host, zuerst mit seinen
  lokalen Werkzeugen, keine Gegenfragen, knappes Ergebnis im geforderten Format. Die Mutter übernimmt Ergebnisse
  wörtlich und führt mehrere Klone je Abschnitt zusammen.

### LAN und Klon-Liste

**LAN:** LAN-Modus („Einstellungen → Klone“) bindet den MCP-Server an alle Schnittstellen. Instanzen im LAN-Modus
kündigen sich alle 10 s per UDP an (nie mit Token). Mit gleichem **Team-Secret** (mind. 8 Zeichen, daraus ein
HMAC-Team-Token) koppeln sie automatisch.

**Remote-Klon hinzufügen:** IP/Domain (oder `https://…`), Port, Bearer-Token → „Testen“ → gespeichert in `remotes.json`.

**Klon-Liste** („Klone → CLAUDiA-KLONE“): Jede Zeile hat **Prüfen**, **Bearbeiten** (Host/Port), **Admin** und
**Löschen** (nach Bestätigung, entfernt Eintrag und Schlüssel überall). Die Mutter selbst zählt nicht mit.

**Automatisches Wiederfinden:** Beim Start der Mutter und bei jedem „Prüfen“ pingt sie alle Klone an. Antwortet ein
lokaler Klon nicht auf seinem Port (oder liegt dort die Mutter), sucht sie 47920..47949 mit seinem Token ab und trägt
den gefundenen Port ein.

**Statusmeldungen:** Jede Verbindung meldet sich im Verlauf im selben Schema – mit Anzeigename (eingetragener Name,
sonst Hostname; nur Schwestern auf demselben Rechner zeigen ihre ID), Typ, Adresse:Port und aktivem Modell, z. B.

- `Klon vserver verbunden (Abgesichert · 127.0.0.1:47920 · gpt-oss-20b)`
- `Klon bunker verbunden (LAN · 192.168.178.100:47920 · Qwen2.5-Coder-32B)`

„CLAUDiA im LAN gefunden: …“ erscheint nur noch für neue, nicht gekoppelte LAN-Instanzen.

**Achtung:** Die Verbindungen sind einfaches HTTP. Über das Internet nur per SSH-Tunnel, VPN oder TLS-Proxy koppeln.

## 16. Abgesicherte Headless-Klone (Mietserver, SSH-Tunnel, systemd)

> **1-Klon-pro-System-Regel:** Auf jedem Zielsystem läuft nur ein Klon-Dienst. Beim Installieren eines neuen Klon-Pakets wird ein vorhandener Klon-Dienst gestoppt, bevor die neue Instanz startet. Für parallele Instanzen auf einem Rechner bitte die Vollversion verwenden.

### Bauen

**Bauen:** „Einstellungen → Klone → + Abgesicherten Headless-Klon bauen“. Dort wählst du:

- **Name**
- **Zeitlimit:** Unbegrenzt, 1 Stunde, 24 Stunden, 7 Tage, 30 Tage
- **Architektur:** amd64 mit gebündelter Java-Laufzeit, arm64 mit System-Java ≥ 17
- **Paket:** optional `.deb`
- **Ziel:** **Server (SSH-Tunnel 47950+)** oder **Lokal (direkt 47930+)**

### Direkt-Upload per SSH (optional, nur Ziel „Server“)

1. Feld **SSH-Ziel** (*optional, z. B. root@server*) ausfüllen (auch `root@server:2222`).
2. *Nach dem Bau direkt hochladen, installieren & Tunnel starten* anhaken.
3. Optional **SSH-Port** und **SSH-Schlüssel** (`~/.ssh/id_ed25519`, mit `IdentitiesOnly`) angeben.

Nach dem Bau läuft der Upload in vier Schritten, alle mit
`-o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=10` (`-p`/`-P` für den Port, `-i` für den
Schlüssel):

1. **Verbindung & Zielordner:** `ssh <ziel> mkdir -p ~/claudia-clones` (prüft Erreichbarkeit, Server-Schlüssel und
   Anmeldung).
2. **Kopieren:** `scp claudia-clone-<name>.tar.gz <ziel>:claudia-clones/`.
3. **Installieren:** dort entpacken, `install-service.sh --local-port <lokal> --tunnel-target <ziel>` (als root direkt,
   sonst `sudo -n`; mit Häkchen *Alte Klon-Überreste auf dem Server entfernen* zusätzlich `--clean-old`). Das Skript
   löst alle anderen Klon-Dienste ab, startet den eigenen mit `enable --now` und wartet per Health-Check, bis er aktiv
   ist und lauscht (Exit-Code 1 mit `journalctl`-Auszug, wenn nicht). Die Paketkopie mit dem eingebauten Schlüssel wird
   danach – auch im Fehlerfall – wieder gelöscht.
4. **Tunnel:** `ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L <lokal>:127.0.0.1:<PORT> <ziel>`
   zum gemeldeten `PORT:` (auch ein Ausweich-Port; ein alter Tunnel derselben CLAUDiA auf demselben lokalen Port wird
   vorher beendet). Danach prüft CLAUDiA sofort, ob der lokale Tunnel-Port (47950, 47951 …) erreichbar ist.

**Voraussetzung:** SSH-Schlüssel ohne Passwortabfrage und root bzw. sudo ohne Passwort.

Jeder Schritt und jede ssh/scp-Zeile erscheint im Bau-Protokoll (das Token maskiert). Bei Erfolg steht dort
„✓ claudia-clone-<name> läuft auf <ziel> …“. Bei einem Fehler z. B. „Direkt-Upload: Schritt 1/4 (Verbindung &
Zielordner) fehlgeschlagen (Exit-Code 255): Permission denied (publickey). – Anmeldung abgelehnt – SSH-Schlüssel für
dieses Ziel einrichten (ssh-copy-id) oder Schlüsseldatei angeben“. Der gebaute Klon bleibt eingetragen und lässt sich
wie bisher von Hand hochladen.

### Von Hand bauen

```bash
CLONE_SECRET=<64 hex> ./build-secure-clone.sh --name hetzner-1 --expires 7d --arch amd64 [--deb] [--port 47920]
```

Optionen von `build-secure-clone.sh`: `--name`, `--expires never|1h|24h|7d|30d|<n>h|<n>d|<epochMillis>`, `--arch`,
`--deb`, `--out` (Standard `~/claudia-clones`), `--port`, `--online`, `--dry-run`.

**Schlüssel:** Ohne `CLONE_SECRET` wird er erzeugt und einmal ausgegeben. Gebaut wird in einer temporären Arbeitskopie;
der Schlüssel geht nur über die Umgebung und landet nie im `build/`-Ordner.

**Laufzeit:** Im amd64-Klon stammt sie aus dem portablen Temurin 21 unter `~/.cache/claudia-build/` (fehlt es, wird es
einmalig geladen, auch ohne `--online`; `curl` nötig). Ein selbst gesetztes `claudia.jdk` (`CLAUDIA_JDK` oder
`gradle.properties`) geht vor. Verlangt die Laufzeit mehr als glibc 2.31, bricht der Bau ab (`objdump` aus `binutils`
nötig). arm64-Klone nutzen das Java des Servers.

### Eigenschaften und Paket

**Eigenschaften:**

- **Zugang:** MCP nur mit dem eincompilierten Schlüssel (sonst 401).
- **Netz:** keine LAN-Discovery, nur `127.0.0.1` (außer `--bind-all`).
- **Anzeige:** immer ohne Fenster, im Terminal nur `CLAUDiA 2.0.2`.
- **Ablauf:** Danach antwortet er mit `403 {"error":"expired"}` und beendet sich pünktlich von selbst.

**Paket-Inhalt** (`claudia-clone-<name>.tar.gz`): `bin/claudia-clone-<name>`, `lib/`, `runtime/` (amd64), `start.sh`,
`stop.sh`, `install-service.sh`, `uninstall-service.sh`, `claudia-clone-<name>.service`.

### Auf dem Server installieren

```bash
# auf dem Server
tar xzf claudia-clone-hetzner-1.tar.gz && ./claudia-clone-hetzner-1/start.sh
./claudia-clone-hetzner-1/stop.sh                    # beenden
# dauerhaft als systemd-Dienst (legt Nutzer claudia-clone an, kopiert nach /opt/claudia-clone-<name>,
#  löst alte Klon-Dienste ab, startet mit enable --now und prüft; nur vorbereiten: --no-start)
sudo ./claudia-clone-hetzner-1/install-service.sh [--port 47920] --local-port 47950 --tunnel-target root@server
# auf diesem Rechner (den fertigen Befehl gibt install-service.sh als TUNNEL: aus) (-f: Hintergrund; ServerAlive*: Tunnel bleibt offen, tote Verbindung wird erkannt;
#  ExitOnForwardFailure: belegter lokaler Port → sofort Fehler)
ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>
```

**`install-service.sh`** arbeitet so:

1. **Aufräumen:** erkennt alte Klon-Dienste (`systemctl list-units`/`list-unit-files 'claudia-clone-*.service'` und die
   Unit-Dateien), stoppt und deaktiviert jeden einzeln und beendet von Hand gestartete Klon-JVMs (nie sich selbst oder
   die eigene ssh-/sudo-Sitzung).
2. **Starten** (seit 0.9.18): `systemctl daemon-reload && systemctl enable --now claudia-clone-<name>`.
3. **Prüfen:** per Health-Check (`systemctl is-active` + lauschender Port, `--wait <s>`, Standard 60).
4. **Ausgeben:** erst dann `STATUS: active`, `PORT:`, `TOKEN:` und den fertigen `TUNNEL:`-Befehl.

Mit `--tunnel-target <nutzer@host>` und `--local-port <port>` (optional `--ssh-port <n>`) ist der Tunnel-Befehl sofort
ausführbar, ohne `<nutzer>`-Platzhalter. Ohne Ziel nimmt das Skript den aufrufenden Nutzer und FQDN bzw. erste IP des
Servers. `--no-start` installiert nur (andere Klon-Dienste laufen dann weiter, `STATUS: installed`).

**Starten und Stoppen:**

- **`start.sh`:** startet im Hintergrund auf dem Bau-Port; weitere Optionen werden durchgereicht
  (`./start.sh --strict-port`). Läuft der Klon schon als systemd-Dienst, startet es keinen zweiten; ist der Dienst
  installiert, aber gestoppt, startet es ihn über systemd (als root direkt, sonst per `sudo -n`).
- **`stop.sh`:** beendet den aus diesem Ordner gestarteten Klon (SIGTERM, nach 10 s SIGKILL). Läuft er als Dienst:
  `sudo systemctl stop claudia-clone-<name>` (als root erledigt `stop.sh` das selbst).
- **systemd-Unit:** startet bei Absturz neu (nach 10 s, höchstens 5 Mal in 5 Minuten), nach Ablauf des Zeitlimits
  nicht. Das `.deb` installiert die Unit nach `/lib/systemd/system/`, startet sie aber nicht.
- **Server-Klone hinter einem Tunnel:** Weicht der Klon vom Tunnel-Port ab, zeigt der Tunnel ins Leere – dort
  `--strict-port` nutzen oder den Port per „Bearbeiten“ anpassen.

**Home des Dienst-Benutzers (ab 0.9.31).** Java liest `user.home` unter Linux aus `/etc/passwd`, nicht aus `HOME`. Stand
dort `/nonexistent`, scheiterte z. B. `schedule_task` an `schedules.json.tmp`.

`install-service.sh` legt `claudia-clone` deshalb mit `/var/lib/claudia-clone-<name>` als Home an (bzw. stellt es per
`usermod -d` um), erstellt darin `.config/claudia`, und die Unit setzt `HOME` und `JAVA_TOOL_OPTIONS=-Duser.home=…`.
Die Meldung `Picked up JAVA_TOOL_OPTIONS` im Journal ist normal. Klone von früher neu bauen und erneut installieren.

### Entfernen und Aufräumen (ab 0.9.31)

Nach der Installation liegt das Skript auf dem Server unter
`/opt/claudia-clone-<name>/` (die hochgeladene Kopie wird beim Direkt-Upload gelöscht).

```bash
sudo /opt/claudia-clone-hetzner-1/uninstall-service.sh                       # diesen Klon entfernen, Daten bleiben
sudo /opt/claudia-clone-hetzner-1/uninstall-service.sh --purge               # … samt /var/lib/claudia-clone-hetzner-1
sudo /opt/claudia-clone-hetzner-1/uninstall-service.sh --clean-old [--purge] # nur Reste ANDERER Klone; dieser bleibt
```

- **Ohne `--clean-old`:** Dienst stoppen und deaktivieren, `/etc/systemd/system/claudia-clone-<name>.service` und
  `/opt/claudia-clone-<name>` löschen, `systemctl daemon-reload`.
- **`install-service.sh --clean-old`:** löscht, sobald der neue Dienst läuft, Unit-Dateien und `/opt`-Ordner aller
  anderen Klone. Startet er nicht, bleiben sie erhalten. Daten unter `/var/lib` bleiben. Nicht zusammen mit
  `--no-start`.
- **`.deb`-Klone** behalten ihre Programmdateien; die Skripte nennen dafür `apt purge <paket>`.
- **Systemnutzer** `claudia-clone` bleibt bestehen.
- **Klon in CLAUDiA löschen:** beendet auch den lokalen `ssh -L`-Tunnel dieses Klons. Auf dem Server bleibt der Klon
  installiert – dort `uninstall-service.sh` ausführen.

### Klon-Karte und Admin-Overlay

**Klon-Karte:** Unter jedem gebauten Klon stehen aufklappbar Paketpfade, Start, Stopp, SSH-Tunnel, Dienst und
„Token kopieren“, jeweils mit Kopier-Knopf.

**Admin-Overlay** („Admin“ in der Klon-Zeile):

1. **System & Ressourcen** – Hostname, OS, Uptime, CPU-Last, RAM, Festplatte, lauschende Ports (live alle 5 s).
2. **Dienste & Prozesse** – systemd-Dienste mit Start/Stopp/Neustart nach Bestätigung, Top-Prozesse.
3. **Logs & Remote-Dateien** – `journalctl` bzw. Log-Dateien; Dateien vom Server im Editor öffnen und atomar speichern.
4. **Klon-Steuerung** – Port, Arbeitsordner, Restlaufzeit, aktives Modell wechseln (alle Modelle des Klons, A–Z),
   **Anbieter & Keys auf dem Klon** (Status je Anbieter direkt vom Klon: „✓ gesetzt (Herkunft)“ oder „—“, Modellzahl; per
   Klick eintragen, ändern, löschen), **Klon-Modelle neu laden**, Neustart, sofort widerrufen & beenden,
   Experten-Terminal.

Tab 1 zeigt neben der Systemlast die echte CPU-Auslastung des Containers/Prozesses (cgroup `cpu.stat`, sonst
`ps -eo pcpu`) – wichtig in Proxmox-LXC-Containern, deren Lastanzeige sonst den Host zeigt.

Liefert ein LLM auf einem Headless-Klon `HTTP 429`, weicht der Klon automatisch auf die nächsten freien Modelle seines
Katalogs aus (auch lokale wie Ollama oder das FreeLLMAPI-Gateway; nie kostenpflichtige oder CLI-Modelle).

| MCP-Werkzeug des Klons | Zweck |
|---|---|
| `clone_status` | Status inkl. Ports, Modell, Restlaufzeit |
| `clone_exec` | einzelnen Befehl ausführen |
| `clone_shutdown` | sauber beenden |
| `clone_services` | Dienste auflisten/starten/stoppen/neu starten (ohne Rechte zweiter Versuch mit `sudo -n`) |
| `clone_logs` | Journal bzw. Log-Datei lesen |
| `clone_read_file`, `clone_write_file` | Datei lesen bzw. atomar schreiben (≤ 1 MB, `expected_modified_ms`) |
| `clone_control` | Arbeitsordner wechseln, Neustart (unter systemd per Exit 75) |
| `clone_get_models`, `clone_set_model` | aktives LLM sehen (alle Modelle des Klons) bzw. live umschalten |
| `clone_get_provider_status` | Status aller Anbieter-Keys des Klons (gesetzt, Herkunft – nie der Key), Modellzahl, freie Quellen an/aus |
| `clone_refresh_models` | alle Modelle des Klons sofort neu laden (lokal inkl. llama.cpp, Anbieter mit Key, eigene Endpunkte), A–Z |
| `clone_set_provider_key`, `clone_delete_provider_key` | Anbieter-Key (Hugging Face, OpenRouter, Groq, Mistral, eigener Endpunkt) im `config.properties` des Klons setzen bzw. löschen – der Klon lädt seine Modelle sofort neu |

Ältere Klon-Builds ohne ein Werkzeug melden „Dieser Klon nutzt eine ältere Build-Version – bitte Klon neu
bauen/aktualisieren“.

## 17. Headless-Paket für das LAN (ohne Schlüssel-Zwang)

Neben dem Desktop-Paket gibt es ein schlankes Headless-Paket ohne Desktop-/X11-Abhängigkeiten (nur `libc6`):
`claudia-headless_2.0.2_amd64.deb` bzw. `claudia-headless_2.0.2_amd64.tar.gz`.

Es bringt eine eigene Java-Laufzeit, den Befehl `claudia-headless` und den systemd-Dienst `claudia-headless.service` mit
(installiert, nicht gestartet). Optionen stehen in `/etc/default/claudia-headless`, beim `.tar.gz` über
`sudo ./install-service.sh [--no-auth] [--port n]`.

```bash
sudo dpkg -i claudia-headless_2.0.2_amd64.deb
sudoedit /etc/default/claudia-headless        # z. B. CLAUDIA_ARGS="--port 47920 --no-auth"
sudo systemctl enable --now claudia-headless
```

### Zugang ohne Token

- **`--no-auth`** (oder `lan_no_auth=true` in `config.properties`): Anfragen aus privaten Netzen (`127.0.0.1`,
  `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) brauchen keinen Bearer-Token; **alle anderen Absender werden strikt
  abgewiesen (403)** – auch mit gültigem Token. Abgesicherte Klone verlangen immer ihren Schlüssel.
- **Achtung:** Ohne Token darf jedes Gerät im LAN dem Klon Aufgaben geben und lesend auf seine Dateien zugreifen – nur
  in vertrauenswürdigen Netzen nutzen.
- **Ab Werk** startet der Dienst mit `--headless --no-auth --port 47920` (in `claudia-headless.service` und
  `/etc/default/claudia-headless`), damit die Mutter ihn per „Verbinden“ ohne Token koppeln kann.
- **Mit Token stattdessen:** `CLAUDIA_ARGS="--port 47920"` in `/etc/default/claudia-headless` (bzw.
  `install-service.sh --with-token`), dann `systemctl restart claudia-headless`. Der Handshake (`initialize`) meldet
  `serverInfo.no_auth=true`.
- **Laufzeit** unbegrenzt (kein Ablaufdatum), **Port** wie gewohnt 47920 (belegt → nächster freier).

### In der Mutter

Die Karte *Einstellungen → 3 Klone → CLAUDiA-KLONE* hat drei Blöcke:

- **Diese Instanz (Mutter)**
- **Lokales Netzwerk:** LAN-Modus, Team-Secret, „Im LAN gefunden“, „LAN-Klone suchen“
- **Verbundene & gebaute Klone:** Klon-Karten, „+ Remote-Klon hinzufügen“, „+ Abgesicherten Headless-Klon bauen“

**Klon verbinden:**

- Ein gefundener Klon mit `--no-auth` trägt die Marke **„ohne Token“** und hat statt des Token-Felds nur
  **„Verbinden“**.
- Andere gefundene Klone haben ein optionales Token-Feld und **„Koppeln“** (leer = ohne Token versuchen).
- Nach dem Verbinden steht der Klon dauerhaft unter „Verbundene & gebaute Klone“ mit **Prüfen**, **Admin**
  (4-Tab-Overlay) und **Entfernen** (nur aus der Liste; der Klon läuft weiter).
- **„LAN-Klone suchen“** prüft das eigene Subnetz (`x.y.z.1–254`, Ports 47920–47935); Treffer lassen sich genauso
  verbinden.
- Unter *+ Remote-Klon hinzufügen* trägt ein leerer Token ebenfalls einen LAN-Klon ohne Token ein (nur private
  Adressen).

## 18. Setup umziehen, Update-Hinweis, Sprache und Design

**Setup exportieren/importieren** („Klone → Setup umziehen“):

- **Inhalt:** `.zip` mit `config.properties`, `catalog_sources.txt`, `cli_backends.txt` und globalem `memory.md`.
- **Keys:** bleiben draußen – oder wandern mit „Keys verschlüsselt mitnehmen“ (AES-256-GCM, Passwort ≥ 8 Zeichen).
- **Lokal bleiben:** eigenes MCP-Token, Arbeitsordner und Pfad des Hintergrundbilds.

**Über** (Knopf oben rechts):

- `v2.0.2 · Linux`, Lizenz GPL-3.0, `Copyleft 🄯 2026 AHGH`
- Link **„Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE“** (zeigt `THIRD-PARTY-LICENSES.md`)
- Repository https://github.com/meshchosei/claudia

Unten stehen drei gleich breite Knöpfe in einer Reihe:

- **Updates:** Meldung „CLAUDiA v2.0.2 ist aktuell“, neuere Version mit Direktlink oder offline mit Grund.
- **Disclaimer**
- **Schließen**

Die Fenster **Drittanbieter-Lizenzen** und **Datenschutz** haben rechts neben dem Text dieselbe schlanke Bildlaufleiste
wie alle übrigen Bereiche (6 px, grauer Griff ohne Spur; zum Ziehen, beim Überfahren heller).

**Update-Hinweis:** zusätzlich einmal still beim Start (`releases/latest`, Timeout 4 s); `update_url=off` schaltet ab.

**Sprache:** Deutsch/Englisch über die Flaggen unten rechts (`language`); beim ersten Start die Systemsprache.

**Design:** System/Hell/Dunkel und Paletten Bauhaus, Tactical, Nordic, Stealth unten rechts. Das helle Design ist
augenschonend warm statt reinweiß:

| Fläche | Farbe |
|---|---|
| **Hintergrund** (Creme) | `#F4F1EA` |
| **Karten** (Pergament) | `#ECE8DE` |
| **Kopfleiste, Navigation, Eingabefelder** | `#E4DFD3` |
| **Schrift** | `#1E1E1C` |
| **Rahmen** | `#CFC9BA` |

## 19. Dateien und Orte

| Datei/Ordner | Inhalt |
|---|---|
| `~/.config/claudia/config.properties` | Einstellungen, Keys, MCP-Server, Token, `mcp_defaults_initialized` (0600) |
| `~/.config/claudia/commands/` | eigene /befehle (global) |
| `<Arbeitsordner>/.claudia/commands/` | eigene /befehle (Projekt) |
| `~/.config/claudia/memory.md`, `<Arbeitsordner>/.claudia/memory.md` | Gedächtnis |
| `~/.config/claudia/providers.json` | Anbieter (aus `providers.json` des Pakets/GitHub + Free-LLM-Katalog, bearbeitbar, 0600) |
| `~/.config/claudia/catalog_sources.txt` | Katalog-Quellen |
| `~/.config/claudia/cli_backends.txt` | CLI-Programme als Modelle |
| `~/.config/claudia/excluded_models.txt` | ausgeschlossene Modelle |
| `~/.config/claudia/model_health.json` | Erreichbarkeit (★) |
| `~/.config/claudia/remotes.json` | Remote- und Tunnel-Klone (0600) |
| `~/.config/claudia/secure_clones.json` | gebaute abgesicherte Klone mit Schlüssel (0600) |
| `~/.config/claudia/instances/` | laufende Instanzen auf diesem Rechner |
| `~/.config/claudia/shortcuts.json` | Tastenkürzel (Vorgabe bzw. eigene Belegung) |
| `~/.config/claudia/tabs.json` | offene Chat-Tabs: Titel, Ordner, Modell, Entwurf, sichtbares Gespräch (0600) |
| `~/.config/claudia/schedules.json` | Zeitplan / Automationen (0600) |
| `~/.config/claudia/clone/schedules.json` | wiederkehrende Klon-Aufträge (`schedule_task`, 0600) |
| `~/.config/claudia/clone/outbox/` | fertige Ergebnisse für die Mutter; `delivered/` = zugestellt |
| `~/.config/claudia/watches.json` | aktive MCP-Beobachtungen (`mcp_watch`), werden beim Start fortgesetzt (0600) |
| `~/.local/state/claudia/mother.lock` | Mutter-Sperre |
| `~/.local/share/claudia/history/` | Sitzungsarchiv |
| `~/.cache/claudia/scratch/` | Scratch-Ordner der Schwester |
| `~/claudia-clones/` | gebaute Klon-Pakete |
| `~/.local/state/claudia/headless.log` | Log von `--daemon`-Starts (nicht bei abgesicherten Klonen) |

## 20. Fehlerbehebung

| Problem | Lösung |
|---|---|
| **„Kein Modell gefunden“** | Ollama/LM Studio starten, einen kostenlosen Key eintragen oder **↻** neben der Modell-Auswahl – anonyme Anbieter brauchen Netz |
| **Anbieter hängt** (HTTP 502, Timeout, keine Antwort) | **Abbrechen** bzw. `Esc` bricht hart ab (siehe unten) |
| **Modell antwortet mit 429 oder 502** | CLAUDiA weicht selbst auf ein anderes kostenloses Modell aus (siehe unten); sonst ein anderes Modell wählen oder kurz warten |
| **Modell mit ★** | 3 Fehlversuche in Folge – „Jetzt prüfen“ oder warten, bis es wieder antwortet |
| **MCP-Server „Token nötig“** | „Token eingeben“ bzw. bei meshchōsei „Token aus meshchōsei übernehmen“ |
| **Klon „nicht erreichbar“** | „Prüfen“ (sucht lokale Klone auf neuem Port), Tunnel und Port prüfen, Zeitlimit abgelaufen? |
| **„Nur die aktive Mutter-Instanz hat Admin-Rechte“** | in der Mutter arbeiten oder Rolle übernehmen, wenn keine Mutter aktiv ist |
| **`fetch_url gesperrt: lokale/private Adresse`** | gewollt – lokale Dienste mit `run_shell` (`curl`) und Freigabe abfragen |
| **Unbekannter /befehl** | Datei in `~/.config/claudia/commands/` anlegen, `/help` zeigt die vorhandenen |
| **Startet nicht auf altem System** | `/opt/claudia/bin/claudia --selftest`; Paket mit `./build-release.sh` bauen (portables JDK, `claudia.jdk`) |

**Was `Esc` beim Abbrechen tut:** Die laufende HTTP-Anfrage wird verworfen (Verbindung gekappt), MCP-/Klon-Aufrufe
werden unterbrochen, Shell- und CLI-Prozesse samt Kindprozessen beendet. Die Oberfläche ist sofort (< 0,1 s) wieder
frei. Reagiert ein Aufruf selbst darauf nicht, steht zusätzlich „Abgebrochen – der Anbieter reagiert nicht …“ im
Verlauf.

**Beim Ausweichen** werden Anbieter ohne Key und solche, die in dieser Sitzung schon mit HTTP 401/402 abgelehnt haben,
sofort übersprungen (nach einer Key-Änderung wieder zugelassen).

## 21. Bauen aus den Quellen

```bash
./gradlew test                    # Unit-Tests
./gradlew run                     # starten
./gradlew packageDeb              # build/compose/binaries/main/deb/claudia_0.9_amd64.deb
./build-secure-clone.sh --help    # abgesicherten Klon bauen
./gradlew starterZip              # claudia-starter-config.zip im Projektstamm
./gradlew headlessDeb headlessDist   # claudia-headless_2.0.2_amd64.deb / .tar.gz (LAN, ohne Desktop)
./build-release.sh                # Tests + Desktop-.deb + Headless-.deb/.tar.gz + Starter-ZIP + SHA256SUMS nach build/release/
```

**Laufzeit für ältere Zielsysteme:** Die gebündelte Laufzeit stammt aus einem portablen JDK. `./build-release.sh` und
`./build-secure-clone.sh` laden ohne eigene Angabe einmalig Eclipse Temurin 21, prüft die SHA-256-Summe und legt es
unter `~/.cache/claudia-build/` ab (`curl` nötig, anderer Ort: `CLAUDIA_BUILD_CACHE`).

**Direkte Gradle-Aufrufe:** Hier selbst setzen: `claudia.jdk=/pfad/zum/jdk` in `~/.gradle/gradle.properties` (oder
`-Pclaudia.jdk=…` / `CLAUDIA_JDK`).

**Gradle-Properties für Klone:** `cloneName`, `cloneSecret`, `cloneExpiresAt`, `cloneStealth`, `cloneArch`, `clonePort`
(Task `cloneDist`).

## 22. Nachrichtenkanäle

Über einen Nachrichtenkanal erreicht man CLAUDiA ohne Fenster, z. B. vom Telefon aus.

Zur Wahl stehen **Matrix**, **Telegram**, **ntfy**, **E-Mail** und **MeshCore**; der **Git-Monitor** meldet Neues aus
Repositories und liest nur mit.

Einrichten unter **Einstellungen → Nachrichtenkanäle**: je Kanal eine Karte, eigener Tab, Statuspunkt in der
Seitenleiste und ein **Test**-Knopf.

Die folgenden Angaben zu Seitenleiste, Modell, Schreiben, Speichern und Verhalten gelten sinngemäß für alle Kanäle;
Matrix dient als Beispiel.

### Matrix einrichten

**Voraussetzungen:**

1. **Eigenes Matrix-Konto** für CLAUDiA (eigene Nachrichten werden ignoriert – mit deinem Konto würde nichts passieren).
2. **Unverschlüsselter Raum**, in den dieses Konto eingeladen ist. Verschlüsselte Räume kann CLAUDiA nicht lesen; die
   Statusanzeige meldet das. Eine Einladung in den eingestellten Raum nimmt CLAUDiA selbst an.

**Raum-ID:** `!abc123:matrix.org` oder (neuere Räume) ohne Serverteil, z. B. `!xYz9…`. Ein vollständiger
`matrix.to`-Einladungslink kann direkt eingefügt werden; CLAUDiA übernimmt daraus die Raum-ID.

**Verbindung prüfen:** Der Knopf **Test** unter den Verbindungsdaten prüft Homeserver, Token und Raum.

- **Erfolg:** Er wird grün und zeigt `✓ @konto:server`. Eine noch offene Einladung in den Raum zählt als Erfolg.
- **Fehler:** rot mit dem Grund (z. B. „401 Ungültiger Token“, „Raum nicht gefunden“, „Server nicht erreichbar“).
- **Änderung:** Sobald du URL, Token oder Raum-ID änderst, ist der Knopf wieder neutral.

### Seitenleiste

Solange ein Kanal aktiv ist, steht über dem MCP-Status der Block **KANÄLE** mit Statuspunkt, bei ungelesenen Nachrichten
mit **● Neu** und kurzer Vorschau.

- **Sprechblasen-Symbol** (**Chat öffnen**): zeigt den Tab „Matrix“ (im Arbeitsmodus in einer freien Kachel, sonst im
  aktiven Fenster). Ist der Tab schon zu sehen, ist das Symbol ausgegraut und nicht klickbar.
- **Zahnrad** daneben (**Kanäle verwalten**): öffnet **Einstellungen → Nachrichtenkanäle**.
- **Eingeklappte Leiste:** Es erscheint stattdessen ein Kanal-Symbol.

### Modell und Arbeitsprofil

Der Tab „Matrix“ kann ein eigenes Modell und Arbeitsprofil haben, z. B. „Recherche & News“ für Web-Abfragen.

- **Vorgabe** „Standard (aktives Modell)“: Es gelten das globale Standard-Modell und -Profil.
- **„Aktuelles Modell übernehmen“:** hinterlegt das oben in der Hauptleiste gewählte Modell samt dem gerade geltenden
  Arbeitsprofil für den Kanal.
- **`×`:** setzt beides auf Standard zurück.

Die Wahl oben ist zugleich dein Standard für neue Tabs; soll der Kanal davon abweichen, nach dem Übernehmen oben wieder
zurückwechseln. Ist das eigene Modell gerade nicht verfügbar, gilt solange das Standard-Modell.

Wählt man im Tab „Matrix“ ein anderes Modell und ist für den Kanal ein eigenes eingestellt, ändert sich die
Kanal-Einstellung, nicht der Standard. Tab-Preferences eines benannten Matrix-Tabs gehen vor.

### Selbst schreiben

Was du im Tab „Matrix“ eintippst und absendest, geht unverändert in den eingestellten Raum; CLAUDiA antwortet darauf
nicht.

Unter der Nachricht steht „✓ Gesendet“ oder „✗ Nicht gesendet“, bei einem Fehler folgt der Grund (z. B. Kanal nicht
verbunden). Das geht auch, während dort gerade eine Antwort entsteht.

Anhänge und eigene Befehle werden in diesem Tab nicht gesendet, gesendete Nachrichten lassen sich nicht bearbeiten. Für
Aufgaben an die KI einen anderen Tab verwenden. Bei „KI-Auto-Antwort“ kennt die KI deine Nachrichten als
Gesprächszusammenhang.

### Speichern

Die Seite speichert von selbst, einen Speichern-Knopf gibt es nicht. Schalter sowie Modell und Arbeitsprofil gelten
sofort, Textfelder sobald du das Feld oder die Seite verlässt (z. B. mit „Fertig“).

### Verhalten

- **Empfang:** nur aus dem eingestellten Raum, nur Textnachrichten, erst ab dem Start (kein alter Verlauf).
- **Anzeige:** Jede zugelassene Nachricht erscheint im Tab „Matrix“ als Chat-Blase mit `[Matrix · @absender:server]`,
  auch ohne KI-Auto-Antwort. Läuft dort gerade ein Auftrag, erscheint sie danach.
- **Erlaubte Absender:** leer = jedes Mitglied des Raums. Bei KI-Auto-Antwort unbedingt eintragen.
- **Cloud-Modell:** Bei KI-Auto-Antwort gehen eingehende Nachrichten an dessen Anbieter (siehe Abschnitt 9,
  „Serverstandorte und Datenverarbeitung“). Andere Personen im Raum vorher informieren.
- **Freigaben:** Aufträge laufen im eigenen Tab „Matrix“. Schreiben und nicht lesende Befehle brauchen dort **immer**
  eine Freigabe am Rechner, auch wenn „Im Nutzerverzeichnis automatisch erlauben“ an ist; headless werden sie
  abgelehnt. Lesende Werkzeuge laufen ohne Rückfrage.
- **Einschränkungen:** CLI-Modelle arbeiten dort ohne Werkzeuge, Aufträge werden nicht an Klone weitergegeben.
- **Antworten:** werden wie der Verlauf von Keys und Tokens bereinigt und auf 10 000 Zeichen gekürzt.
- **Mehrere Instanzen** mit derselben Konfiguration: Es empfängt nur eine.
- **Abgesicherte Headless-Klone** haben keine Nachrichtenkanäle.

### Headless

Ohne Oberfläche trägst du den Kanal in `config.properties` ein und startest danach neu:

```properties
channel.matrix.enabled=true
channel.matrix.homeserver_url=https://matrix-client.matrix.org
channel.matrix.access_token=<Token>
channel.matrix.default_room_id=!abc123:matrix.org
channel.matrix.allowed_senders=@ich:matrix.org
channel.matrix.auto_reply=true
```

Der Token liegt wie die API-Keys in `config.properties` (Rechte 0600) und wird beim Setup-Export nur verschlüsselt
mitgenommen.

### Token-Sparmodus

**Token-Sparmodus (ohne Werkzeuge)** lässt das Werkzeug-Schema weg (je Anfrage etwa 6.000–8.000 Input-Tokens weniger).

- **Standard für alle Tabs:** unter *Einstellungen → Modelle & Katalog*.
- **Je benanntem Tab:** überschreibt ihn das `⚙` (Global / An / Aus).
- **Profil „Vorsichtiger Prüfer“:** arbeitet immer ohne Werkzeuge.

### Token-Sparmodus je Kanal

Jede Kanal-Karte hat den Schalter **Token-Sparmodus**: Die Antwort entsteht als reiner Text-Chat, das Werkzeug-Schema
wird gar nicht erst mitgeschickt (spart je Anfrage mehrere tausend Eingabe-Tokens).

Bei allen Kanälen außer Matrix ist er ab Werk **an**. Tab-Preferences (`⚙`) des Kanal-Tabs gehen vor.

### Telegram

1. **Bot** bei @BotFather anlegen.
2. **Bot-Token** eintragen.
3. **Erlaubte Chat- oder User-IDs** eintragen. Ohne Eintrag nimmt der Kanal nichts an (`*` = alle).

Die eigene ID zeigt der Hinweis „Nachricht ignoriert“, sobald du dem Bot schreibst. Beim Start wartende Nachrichten
werden verworfen.

### ntfy

- **Server-URL** (Vorgabe `https://ntfy.sh`) und **Thema**, optional Access Token oder Benutzer/Passwort.
- **Sicherheit:** Wer das Thema kennt, kann Aufträge geben – lang und zufällig wählen oder mit Zugang schützen.
- **Eigene Antworten** tragen das Schlagwort `claudia` und werden beim Empfang übergangen.

### E-Mail (IMAP und SMTP)

**Einzutragen:** IMAP- und SMTP-Server mit Port, Benutzer, Passwort (möglichst ein App-Passwort), Ordner (`INBOX`),
optional ein Betreff-Filter wie `[CLAUDiA]`, erlaubte Absender und das Abruf-Intervall.

**Verarbeitung:** Verarbeitet und als gelesen markiert wird nur neue Post erlaubter Absender; eigene und maschinelle
Post wird ignoriert. Antworten gehen mit `Re:` und `In-Reply-To` an die geprüfte Absenderadresse. Ohne TLS nur zum
eigenen Rechner (127.0.0.1).

**Zertifikatsfehler:** Meldet der Test `No subject alternative DNS name matching …`, lautet das Zertifikat auf einen
anderen Rechnernamen (häufig bei Shared Hosting: auf den des Providers).

1. **Am besten** den Namen des Providers als IMAP-/SMTP-Server eintragen.
2. **Geht das nicht,** hilft **„Abweichendes TLS-Zertifikat erlauben“** (Standard: aus). Nur für eigene bzw.
   Shared-Hosting-Mailserver!

Der Rechnername wird dann nicht geprüft: Wer sich in die Verbindung setzen kann und irgendein gültiges Zertifikat
besitzt, könnte das Passwort mitlesen. Selbst ausgestellte oder abgelaufene Zertifikate bleiben abgelehnt.

**SMTP:** Port 587 (und 25) verbindet mit STARTTLS, Port 465 und alle anderen direkt mit TLS. Angemeldet wird mit
`AUTH PLAIN` oder `AUTH LOGIN`.

Scheitert das Senden, steht im Tab „E-Mail“ eine Fehlerzeile mit der Antwort des Servers (z. B. `SMTP 535 …`), und der
Kanal bleibt auf „Fehler“, bis wieder eine Mail hinausgeht. „Test“ prüft die Anmeldung und ob der Server die
Absenderadresse annimmt, ohne etwas zu versenden.

### MeshCore

Nutzt den MCP-Server von meshchōsei (Name aus „MCP & Vernetzung“ oder Adresse mit Token), optional Kanal- oder
Node-Filter und erlaubte Nodes.

**Länge:** Antworten sind **höchstens 120 Zeichen** lang. Die KI bekommt den Hinweis, sich kurz zu fassen; was darüber
hinausgeht, wird am Wortende abgeschnitten. Bietet der Server kein Sende-Werkzeug an, kann der Kanal nur mitlesen.

**Empfang:** Empfangen wird nur, was der Companion-Node selbst entschlüsselt. Ein Kanal wie `#test` muss deshalb
**im Node** eingerichtet sein (genau mit `#`, daraus entsteht der Schlüssel); der Filter in CLAUDiA allein genügt nicht.
Fehlt er, steht das beim Kanal, ebenso wenn meshchōsei keinen Node verbunden hat.

Bei Kanalnachrichten ist der Absender der Node-Name, genau so muss er unter den erlaubten Absendern stehen.

### Git-Monitor

Meldet neue **Issues**, **Kommentare** und **Pull/Merge Requests** im Tab „Git-Monitor“. Er stellt nur Leseanfragen:
Veröffentlicht wird nie etwas, auch nicht mit KI-Auto-Antwort.

- **Überwachte Repositories:** je Zeile oder durch Komma getrennt, als Kurzform (`github:owner/repo`,
  `codeberg:owner/repo`, `gitlab:owner/repo`) oder als Adresse (`https://git.example.org/owner/repo`). Bei eigenen
  Servern erkennt CLAUDiA die Plattform selbst; klappt das nicht, `gitea:`, `forgejo:`, `gitlab:` oder `github:` vor die
  Adresse setzen.
- **Eigene Benutzernamen ignorieren:** Was diese Konten schreiben, wird nicht gemeldet.
- **API-Token** (optional): für private Repositories und höhere Limits, Leserecht genügt. Liegen die Repositories auf
  mehreren Servern, je Server angeben: `github.com=…, codeberg.org=…`. So bekommt kein Server den Token eines anderen.
- **Abruf-Intervall:** ab 10 Sekunden, Vorgabe 300. GitHub erlaubt ohne Token 60 Abrufe je Stunde und Anschluss; ein
  Durchgang braucht bis zu zwei je Repository. Bei 300 Sekunden reicht das für zwei Repositories, sonst Token eintragen
  oder das Intervall erhöhen. Ist das Limit aufgebraucht, wartet der Kanal und zeigt, ab wann es weitergeht.
- **Test:** prüft alle eingetragenen Repositories und nennt die, die nicht erreichbar sind.
- **Neue Meldungen weiterleiten an:** schickt jede Meldung zusätzlich über einen eingeschalteten Kanal. Bei E-Mail geht
  sie an die erste erlaubte Adresse, bei Telegram an die erste erlaubte ID, bei MeshCore auf 120 Zeichen gekürzt.
- **KI-Auto-Antwort** (ab Werk aus): schreibt einen Antwort-Entwurf in den Tab. Was du dort selbst eintippst, geht
  anders als in den übrigen Kanal-Tabs an die KI, z. B. um den Entwurf zu ändern. Kommentare stammen von Fremden,
  deshalb den Token-Sparmodus (ohne Werkzeuge) hier anlassen.

**Erster Abruf:** CLAUDiA merkt sich nur den Stand (`git_monitor.json` im Datenordner). Nach einem Neustart kommt nach,
was inzwischen neu ist; nach mehr als sieben Tagen Pause beginnt die Überwachung neu.

**Nicht gemeldet** werden Bearbeitungen, Statuswechsel und Anmerkungen an einzelnen Code-Zeilen (Reviews) bei GitHub und
Gitea/Forgejo. GitLab-Server können Kommentare nur mit Token herausgeben; das steht dann beim Kanal, Issues und Merge
Requests kommen trotzdem.

### Cache-Read im Token-Zähler

Zähler und Tooltips weisen **Neu-Input**, **Cache-Read** und **Output** getrennt aus; `token_stats.json` speichert die
Cache-Anteile als `cache_read_input_tokens` und `cache_creation_input_tokens`.

### MCP-Block der Seitenleiste

Ist der eigene MCP-Server ausgeschaltet und kein externer Server eingetragen, blendet die Seitenleiste den MCP-Block aus.

## Rufname der Instanz

Laufen mehrere Klone, zeigt der Rufname, wer antwortet.

**Auswahl** beim Bauen und Bearbeiten eines Klons unter „Rufname der Instanz“:

- **Klon-Name** (Standard, z. B. `tochter` bei `claudia-clone-tochter`)
- **CLAUDiA**
- **Eigener Name** (höchstens 40 Zeichen)

Im laufenden Betrieb änderbar im Klon-Admin unter „Kanäle & Diagnose“, wirksam ab der nächsten Nachricht. Gespeichert
wird er als `clone.displayName` in der `config.properties` des Klons.

Das Modell erfährt den Namen im System-Prompt. In den Kanälen steht er so:

| Kanal | Darstellung |
|---|---|
| **ntfy** | als Titel |
| **E-Mail** | als Anzeigename des Absenders |
| **Matrix, Telegram, MeshCore** | kein solches Feld, er steht vor dem Text (`Bunker: …`) |

Bei MeshCore zählt er zu den 120 Zeichen. Heißt die Instanz CLAUDiA, wird nichts vorangestellt.

Ein Paket, das nur den Rufnamen mitbringt, lässt Kanäle, Modell und Keys auf dem Server unverändert.

## Selbstbereinigung (Wipe) für Klon- und Headless-Instanzen

Ein Klon auf einem entfernten Server kann seine Daten selbst überschreiben und löschen: nach Ablauf einer Zeit oder auf
Befehl. Ohne die folgenden Einträge ist die Funktion aus. Die Oberfläche löst sie **nie** aus.

Die Einträge gehören in die `config.properties` des Klons (beim systemd-Klon
`/var/lib/<paket>/.config/claudia/config.properties`), danach den Klon neu starten:

```properties
# ISO-Zeitpunkt (2026-12-31T23:00:00Z, ohne Zeitzone = Ortszeit) oder Laufzeit in Stunden (72 bzw. 72h)
clone.expires.at=72h
# Sicherheits-Code für den Fernbefehl, mindestens 8 Zeichen
clone.wipe.pin=<langer-zufälliger-code>
```

- **Ablaufzeit:** Geprüft beim Start und im Betrieb (höchstens 30 s Verzug). Eine Laufzeit in Stunden wird beim ersten
  Start als fester Zeitpunkt zurückgeschrieben, ein Neustart verlängert sie nicht.
- **Fernbefehl:** Ein freigegebener Absender schickt über einen aktiven Kanal (nicht den Git-Monitor) genau
  `/wipe <PIN>` (bei E-Mail als ganzen Text oder ganzen Betreff, ohne Signatur). Der Befehl geht nie an das Modell.
  Nach fünf Fehlversuchen wird der Absender 15 Minuten ignoriert.
- **Absender prüfen:** Matrix ohne Absenderliste: jeder im Raum mit PIN. ntfy kennt keine Absender, dort schützen nur
  Thema, Zugang und PIN. Die PIN steht im Klartext in der Nachricht und damit im Verlauf des Dienstes.
- **Abgesicherte Klone** starten mit gesetzter PIN ihre eingerichteten Kanäle nur für diesen Befehl; alles andere wird
  verworfen.

### Beim Klon-Bau mitgeben

Das geht unter *Abgesicherten Headless-Klon bauen* (nur Ziel „Server“):

1. **Kanäle anhaken** unter „Nachrichtenkanäle“ (alle sind wählbar; vorgewählt sind die hier eingeschalteten außer
   MeshCore, weil es an der Hardware hängt).
2. **Ablaufzeit und Wipe-PIN** bei Bedarf eintragen.
3. **Ziel-Daten der Schwester** prüfen: Unter jedem angehakten Kanal stehen sie (z. B. eigenes ntfy-Thema, eigene
   Matrix-Raum-ID, eigenes Postfach), vorausgefüllt mit den hiesigen Werten.

Änderungen gelten nur für das Paket, die Einstellungen dieser Instanz bleiben unverändert. Wird beim ntfy-Server, beim
Postfach-Benutzer oder beim MCP-Server etwas geändert, entfallen die dazugehörigen nicht geänderten Zugangsdaten bzw.
die Absenderadresse. Fehlt ein Pflichtwert, wird nicht gebaut.

**Was ins Paket kommt:** Nur diese Werte kommen als `config.properties` hinein – samt Tokens und Passwörtern der
gewählten Kanäle.

- **`install-service.sh`** übernimmt sie in den Datenordner (dort ersetzt sie vorhandene `channel.*`- und
  Wipe-Einträge) und löscht die Kopie im Paket.
- **`start.sh`** übernimmt sie nur, wenn noch keine `config.properties` da ist.
- **Ohne Auswahl** und ohne Wipe-Angaben bleibt die Konfiguration auf dem Server unberührt.

Abgesicherte Klone nutzen die Kanäle nur für `/wipe` und die Bestätigung. Telegram: Einen Bot kann nur eine Instanz
abfragen, für den Klon also einen eigenen nehmen.

**Setup exportieren** hat ebenfalls eine Kanal-Auswahl (nur eingerichtete Kanäle, ohne eigene Ziel-Felder); nicht
angehakte Kanäle fehlen im Archiv. MeshCore ist auch dort nicht vorgewählt. Ablaufzeit und PIN wandern nie über das
Archiv.

### Was gelöscht wird

- **Daten:** alles im Datenordner (Einstellungen, API-Keys, Tokens, Tabs, Verläufe, Gedächtnis, Vorlagen, Logs),
  Sitzungsarchiv und Scratch-Ordner.
- **Verfahren:** Jede Datei wird erst mit Zufallsbytes, dann mit Nullen überschrieben. Symbolischen Links wird nicht
  gefolgt, der Arbeitsordner bleibt.
- **Programm:** Dazu, soweit schreibbar, die eigenen Jars sowie beim Klon-Paket `install-service.sh` (enthält das Token)
  und das `.tar.gz` daneben.

Danach folgen die Bestätigung „Klon-Daten bereinigt. Instanz beendet.“ und das Prozessende. Zurück bleibt nur die Datei
`wiped` (Zeitpunkt), die einen erneuten Start verhindert; zum Wiederverwenden löschen (`install-service.sh` tut das
selbst).

### Grenzen

- **systemd-Dienst:** Das Programm samt eingebautem Schlüssel liegt unter `/opt/<paket>` und gehört `root`. Der Dienst
  darf es nicht löschen; entfernt werden nur seine Daten. Den Rest löscht
  `sudo /opt/<paket>/uninstall-service.sh --purge`.
- **Spuren auf dem Server:** Journal-Einträge, `/etc/default/…`, Umgebungsvariablen, Sicherungen und Snapshots bleiben.
- **SSDs und Copy-on-Write:** Überschreiben ist dort keine Garantie. Kompromittierte API-Keys zusätzlich beim Anbieter
  sperren.
- **Gleicher Datenordner:** Läuft auf demselben Rechner die Oberfläche als Mutter damit, wird nichts gelöscht.
