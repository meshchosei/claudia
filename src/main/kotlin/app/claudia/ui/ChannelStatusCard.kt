package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.ChannelUnread
import app.claudia.i18n.tr

/** Kennungen (Tests, Barrierefreiheit), jeweils + Kanalname. */
const val CHANNEL_CARD_ROW = "Kanal: "
const val CHANNEL_OPEN = "Chat öffnen: "
const val CHANNEL_MANAGE = "Kanäle verwalten: "
const val CHANNEL_RAIL = "Kanal-Symbol: "
const val CHANNEL_NEW = "● Neu"

/** Farbe und Kurztext zum Zustand eines Kanals (Einstellungen, Seitenleiste). */
@Composable
internal fun channelStatusLook(status: ChannelStatus?): Pair<Color, String> {
    val b = LocalBauhaus.current
    return when (status?.state ?: ChannelStatus.State.DISCONNECTED) {
        ChannelStatus.State.CONNECTED -> (if (status?.error == null) b.green else b.yellow) to tr("Verbunden")
        ChannelStatus.State.CONNECTING -> b.yellow to tr("Verbindet …")
        ChannelStatus.State.ERROR -> b.red to tr("Fehler")
        ChannelStatus.State.DISCONNECTED -> b.muted to tr("Getrennt")
    }
}

private data class ShownChannel(val type: ChannelType, val color: Color, val state: String, val unread: ChannelUnread?)

/** Aktivierte Kanäle: laufende und solche, die eine andere Instanz empfängt. */
@Composable
private fun shownChannels(app: Claudia): List<ShownChannel> {
    val running by app.channels.channels.collectAsState()
    val blocked by app.channels.blocked.collectAsState()
    val unread by app.channelUnread.collectAsState()
    val muted = LocalBauhaus.current.muted
    return ChannelType.entries.filter { it in running || it in blocked }.map { type ->
        val channel = running[type]
        if (channel == null) ShownChannel(type, muted, tr("Andere Instanz empfängt"), null)
        else key(channel) {
            val status by channel.status.collectAsState()
            val (color, text) = channelStatusLook(status)
            ShownChannel(type, color, text, unread[type])
        }
    }
}

/** Kanäle, deren Tab gerade zu sehen ist (im Layout und nicht von Einstellungen, Hilfe oder Editor verdeckt). */
@Composable
private fun openChats(app: Claudia): Set<ChannelType> {
    val tabs by app.sessions.collectAsState()
    val active by app.activeTab.collectAsState()
    val layout by app.stage.layout.collectAsState()
    val assigned by app.stage.assigned.collectAsState()
    val vacated by app.stage.vacated.collectAsState()
    val settings by app.settings.collectAsState()
    val help by app.help.collectAsState()
    val admin by app.admin.collectAsState()
    val editing by app.editing.collectAsState()
    val mainTab by app.mainTab.collectAsState()
    val detached by app.detached.collectAsState()
    return remember(tabs, active, mainTab, detached, layout, assigned, vacated, settings, help, admin, editing) {
        if (settings != null || help || admin != null || editing != null) emptySet()
        else ChannelType.entries.filter { type -> tabs.any { it.channel == type.name && app.onScreen(it) } }.toSet()
    }
}

private fun newLabel(u: ChannelUnread) = tr(CHANNEL_NEW) + if (u.count > 1) " (${u.count})" else ""

/** Karte KANÄLE der rechten Seitenleiste; ohne aktiven Kanal unsichtbar. */
@Composable
internal fun ChannelsStatusCard(app: Claudia) {
    val b = LocalBauhaus.current
    val shown = shownChannels(app)
    if (shown.isEmpty()) return
    val open = openChats(app)
    val total = shown.sumOf { it.unread?.count ?: 0 }
    Card("KANÄLE", b.blue, initiallyOpen = true, alert = total > 0, alertKey = total) {
        shown.forEach { c ->
            Column(Modifier.fillMaxWidth().semantics { contentDescription = CHANNEL_CARD_ROW + c.type.label }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(c.color)); Spacer(Modifier.width(6.dp))
                    Text(c.type.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("  " + c.state, fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    c.unread?.let { u ->
                        Text(newLabel(u), fontSize = 11.sp, fontWeight = FontWeight.Black, color = b.red, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                    val visible = c.type in open
                    SideIconButton(Icons.AutoMirrored.Filled.Chat, tr(if (visible) "Chat ist bereits geöffnet" else "Chat öffnen"),
                        CHANNEL_OPEN + c.type.label, opened = visible) { app.openChannelChat(c.type) }
                    SideIconButton(Icons.Filled.Settings, tr("Kanäle verwalten"), CHANNEL_MANAGE + c.type.label) {
                        app.focusChannel(c.type)
                        app.openSettings(Claudia.SettingsPage.CHANNELS)
                    }
                }
                c.unread?.let { u ->
                    Text("${u.sender}: ${u.preview}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp))
                }
            }
        }
    }
}

/** Eingeklappte Seitenleiste: je aktivem Kanal ein Symbol – Status unten, Ungelesenes oben rechts; Klick öffnet den Chat. */
@Composable
internal fun ChannelRailIcons(app: Claudia) {
    val b = LocalBauhaus.current
    val open = openChats(app)
    shownChannels(app).forEach { c ->
        val visible = c.type in open
        val news = c.unread?.let { "${newLabel(it)} – ${it.sender}: ${it.preview.take(60)}" }
        Tip(listOfNotNull("${c.type.label}: ${c.state}", news, tr(if (visible) "Chat ist bereits geöffnet" else "Chat öffnen")).joinToString("\n")) {
            Box(Modifier.size(width = 30.dp, height = 28.dp)
                .clickable(enabled = !visible) { app.openChannelChat(c.type) }
                .semantics {
                    contentDescription = CHANNEL_RAIL + c.type.label
                    stateDescription = listOfNotNull(c.state, c.unread?.let(::newLabel)).joinToString(" ")
                },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (visible) 0.3f else 1f), modifier = Modifier.size(16.dp))
                Box(Modifier.align(Alignment.BottomEnd).size(7.dp).background(c.color))
                if (c.unread != null) Box(Modifier.align(Alignment.TopEnd).size(9.dp).background(b.red))
            }
        }
    }
}

/** Wird der Kanal-Tab sichtbar (Tab-Wechsel, Layout), gilt er als gelesen. */
@Composable
internal fun ChannelReadEffect(app: Claudia) {
    val tabs by app.sessions.collectAsState()
    val active by app.activeTab.collectAsState()
    val layout by app.stage.layout.collectAsState()
    val assigned by app.stage.assigned.collectAsState()
    val unread by app.channelUnread.collectAsState()
    val mainTab by app.mainTab.collectAsState()
    val detached by app.detached.collectAsState()
    LaunchedEffect(tabs, active, mainTab, detached, layout, assigned) {
        unread.keys.forEach { type -> if (tabs.any { it.channel == type.name && app.onScreen(it) }) app.markChannelRead(type) }
    }
}
