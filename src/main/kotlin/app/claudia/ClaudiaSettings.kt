package app.claudia

import app.claudia.Claudia.ConfigDoc
import app.claudia.Claudia.ConfigKind
import app.claudia.agent.HistoryEvent
import app.claudia.agent.MemoryStore
import app.claudia.i18n.tr
import java.io.File
import kotlinx.coroutines.launch

// Starter-Paket, Konfig-Editor, Setup-Export und -Import.

/** Rumpf von [Claudia.applyStarter]. */
internal fun Claudia.applyStarterImpl(): List<String> {
    val done = StarterPack.apply(config)
    config.onlineSources = true                                    // freie Online-Quellen ab jetzt laden
    excludedModels.reload()
    refreshExcluded()
    _starterOffer.value = false
    history.add(HistoryEvent.Kind.SYSTEM, tr("Starter-Setup geladen: freie Quellen aktiv, {0} Ausschluss-Muster, /befehle {1}",
        StarterPack.EXCLUDE_PATTERNS.size, slash.list().joinToString(" ") { "/" + it.name }))
    scope.launch { runCatching { catalog.refresh(::hasProviderKey) }; discoverModels() }
    return done
}

/** Rumpf von [Claudia.configFile]. */
internal fun Claudia.configFileImpl(kind: ConfigKind): File = when (kind) {
    ConfigKind.CATALOG_SOURCES -> catalog.sources.file
    ConfigKind.CLI_BACKENDS -> cliBackends.file
    ConfigKind.MEMORY_GLOBAL -> memory.file(MemoryStore.Scope.GLOBAL)
    ConfigKind.MEMORY_PROJECT -> memory.file(MemoryStore.Scope.PROJECT)
    ConfigKind.REMOTE_FILE -> _editing.value?.file ?: File("/")
}

/** Rumpf von [Claudia.openConfig]. */
internal fun Claudia.openConfigImpl(kind: ConfigKind) {
    _overlayHost.value = focusedWindow
    val (title, text, hint) = when (kind) {
        ConfigKind.CATALOG_SOURCES -> Triple("KATALOG-QUELLEN", catalogSourcesText(),
            tr("Eine Quelle je Zeile: status <url>, data-json <url> oder readme <url> (https:// oder file:///). # schaltet eine Quelle ab."))
        ConfigKind.CLI_BACKENDS -> Triple("CLI-BACKENDS", cliBackendsText(),
            tr("Eine Zeile je Programm: Name | Modelle | Befehl mit {model}, {prompt}, {dir}. # schaltet ab. Nur vorhandene Programme erscheinen."))
        ConfigKind.MEMORY_GLOBAL -> Triple("GEDÄCHTNIS · GLOBAL", memory.text(MemoryStore.Scope.GLOBAL),
            tr("Ein Fakt je Zeile „- …“, höchstens {0} Stichpunkte à {1} Zeichen. Gilt für alle Projekte.", MemoryStore.MAX_FACTS, MemoryStore.MAX_LEN))
        ConfigKind.MEMORY_PROJECT -> Triple("GEDÄCHTNIS · PROJEKT", memory.text(MemoryStore.Scope.PROJECT),
            tr("Ein Fakt je Zeile „- …“, höchstens {0} Stichpunkte à {1} Zeichen. Gilt nur für diesen Arbeitsordner.", MemoryStore.MAX_FACTS, MemoryStore.MAX_LEN))
        ConfigKind.REMOTE_FILE -> return                    // über openRemoteFile
    }
    _editing.value = ConfigDoc(kind, title, configFile(kind), text, hint)
}

/** Rumpf von [Claudia.saveConfig]. */
internal fun Claudia.saveConfigImpl(text: String): List<String> {
    val doc = _editing.value ?: return listOf("Keine Datei geöffnet")
    val errors = when (doc.kind) {
        ConfigKind.CATALOG_SOURCES -> saveCatalogSources(text)
        ConfigKind.CLI_BACKENDS -> saveCliBackends(text)
        ConfigKind.MEMORY_GLOBAL -> memory.saveText(MemoryStore.Scope.GLOBAL, text)
        ConfigKind.MEMORY_PROJECT -> memory.saveText(MemoryStore.Scope.PROJECT, text)
        ConfigKind.REMOTE_FILE -> return listOf(tr("Remote-Dateien werden über saveRemoteFile gespeichert"))
    }
    if (errors.isEmpty()) {
        if (doc.kind == ConfigKind.MEMORY_GLOBAL || doc.kind == ConfigKind.MEMORY_PROJECT)
            history.add(HistoryEvent.Kind.SYSTEM, tr("Gedächtnis gespeichert: {0}", doc.file.path.replace(System.getProperty("user.home"), "~")))
        _editing.value = null
    }
    return errors
}

/** Rumpf von [Claudia.importSetup]. */
internal fun Claudia.importSetupImpl(zip: File, password: CharArray?): app.claudia.core.SetupBackup.Summary {
    val serverBefore = mcpServerWanted
    val s = app.claudia.core.SetupBackup.import(config, zip, password)
    if (mcpServerWanted != serverBefore) applyMcpServerSetting()
    schedules.reload(); templates.reload(); secureClones.reload(); namedTabs.reload(); tokenTracker.reload(); _agentRole.value = AgentRole.parse(config[AgentRole.KEY]); _toolsEnabled.value = config[TOOLS_KEY] != "false"
    config.language?.let { setLanguage(app.claudia.i18n.Lang.resolve(it)) }
    history.add(HistoryEvent.Kind.SYSTEM, tr("Setup importiert: {0} ({1} Einstellungen, {2} Keys, {3} Dateien)", zip.name, s.settings, s.secrets, s.files.size))
    scope.launch { runCatching { discoverModels() }; runCatching { refreshMcp() } }
    return s
}
