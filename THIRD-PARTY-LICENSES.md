# Drittanbieter-Lizenzen / Third-party licenses

CLAUDiA selbst steht unter der **GNU General Public License v3.0 (GPL-3.0)** (siehe `LICENSE`, Copyleft 🄯 2026 AHGH). Die Pakete (`claudia_1.0.0_amd64.deb`, `claudia-headless_1.0.0_amd64.deb`/`.tar.gz`, abgesicherte Klon-Pakete) enthalten zusätzlich die folgenden Komponenten Dritter. Sie bleiben unter ihren eigenen Lizenzen; deren Texte gelten neben diesem Überblick.

CLAUDiA itself is licensed under the **GNU General Public License v3.0 (GPL-3.0)** (see `LICENSE`). The packages additionally contain the following third-party components, which remain under their own licenses.

## Bibliotheken (in lib/ bzw. /opt/claudia/lib/app/)

| Komponente | Version | Lizenz | Quelle |
|---|---|---|---|
| Kotlin Standard Library (`kotlin-stdlib`, `-jdk7`, `-jdk8`) | 1.9.24 / 1.9.23 | Apache License 2.0 | https://github.com/JetBrains/kotlin |
| JetBrains Compose Multiplatform (Desktop: runtime, ui, foundation, animation, material, material3, Material Icons) | 1.6.11 | Apache License 2.0 | https://github.com/JetBrains/compose-multiplatform |
| AndroidX / Jetpack Compose-Basis (collection, annotation, lifecycle) – über Compose Multiplatform | wie mitgeliefert | Apache License 2.0 | https://developer.android.com/jetpack/androidx |
| Material Design Icons (`material-icons-core`, `-extended`) | über Compose 1.6.11 | Apache License 2.0 | https://github.com/google/material-design-icons |
| Skiko (Kotlin-Bindung für Skia, `skiko-awt`, `skiko-awt-runtime-linux-x64`) | 0.8.4 | Apache License 2.0 | https://github.com/JetBrains/skiko |
| Skia (in der nativen Skiko-Bibliothek `libskiko-linux-x64.so`, nur Desktop-Paket) | über Skiko 0.8.4 | BSD-3-Clause | https://skia.org |
| kotlinx.coroutines (`core`, `swing`) | 1.8.1 | Apache License 2.0 | https://github.com/Kotlin/kotlinx.coroutines |
| kotlinx-datetime | über Compose | Apache License 2.0 | https://github.com/Kotlin/kotlinx-datetime |
| kotlinx atomicfu | 0.23.2 | Apache License 2.0 | https://github.com/Kotlin/kotlinx-atomicfu |
| JetBrains Java Annotations (`org.jetbrains:annotations`) | 23.0.0 | Apache License 2.0 | https://github.com/JetBrains/java-annotations |
| JSON in Java (`org.json:json`) | 20240303 | Public Domain | https://github.com/stleary/JSON-java |

Skia bringt in `libskiko-linux-x64.so` weitere Bibliotheken mit (u. a. HarfBuzz – MIT/„Old MIT“, ICU – Unicode License, FreeType – FreeType License, libpng – PNG Reference Library License, zlib – zlib License, Expat – MIT). Maßgeblich sind die Lizenzangaben der jeweiligen Skia-/Skiko-Version.

Kotlinx Serialization wird **nicht** verwendet.

Nur zum Bauen und Testen, **nicht** in den Paketen: Gradle (Apache 2.0), Kotlin-Compiler (Apache 2.0), JUnit 4.13.2 (Eclipse Public License 1.0), kotlinx-coroutines-test (Apache 2.0), Compose UI Test (Apache 2.0).

## Java-Laufzeit (in runtime/ bzw. /opt/claudia/lib/runtime/)

| Komponente | Version | Lizenz |
|---|---|---|
| OpenJDK-Laufzeit (mit `jpackage` bzw. `jlink` aus dem Paket-JDK erzeugt) | 21.0.13.1 (Eclipse Temurin) | GNU General Public License, Version 2, mit Classpath Exception (GPLv2+CE) |

Die vollständigen Lizenz- und Hinweistexte der OpenJDK-Module liegen in jedem Paket unter **`runtime/legal/`** (Desktop: `/opt/claudia/lib/runtime/legal/`, Headless: `/opt/claudia-headless/runtime/legal/`). Der Quellcode von OpenJDK ist unter https://openjdk.org bzw. beim jeweiligen JDK-Anbieter verfügbar. Durch die Classpath Exception erstreckt sich die GPL nicht auf CLAUDiA, das die Laufzeit nur nutzt.

## Lizenztexte

- **Apache License 2.0:** https://www.apache.org/licenses/LICENSE-2.0
- **BSD-3-Clause:** https://opensource.org/license/bsd-3-clause
- **GPLv2 mit Classpath Exception:** https://openjdk.org/legal/gplv2+ce.html (sowie `runtime/legal/java.base/LICENSE`)
- **GPL-3.0 (CLAUDiA):** `LICENSE` im Paket, https://www.gnu.org/licenses/gpl-3.0.html

## Online-Dienste

CLAUDiA kann sich auf Wunsch mit KI-Diensten Dritter verbinden (z. B. OpenRouter, Groq, Hugging Face, Mistral, anonyme Anbieter aus dem Free-LLM-Katalog). Deren Nutzungsbedingungen gelten unabhängig von dieser Software; die Kataloglisten stammen aus den öffentlichen Projekten `open-free-llm-api/awesome-freellm-apis` und `mnfst/awesome-free-llm-apis`.
