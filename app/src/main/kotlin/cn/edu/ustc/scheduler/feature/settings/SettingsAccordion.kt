package cn.edu.ustc.scheduler.feature.settings

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.components.RowChevron
import cn.edu.ustc.scheduler.ui.theme.LightUstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

class SettingsPosition(saved: Bundle?) {
    val scroll = ScrollState(saved?.getInt("settings_scroll") ?: 0)
    internal var expanded by mutableStateOf(saved?.getString("settings_section"))
    fun save(out: Bundle) {
        out.putInt("settings_scroll", scroll.value)
        out.putString("settings_section", expanded)
    }
}

internal enum class Glyph(val asset: String) {
    Campus("campus"), Mail("mail"), Messages("messages"), Scan("scan"), Web("web"), Calendar("calendar"),
    Heart("heart"), Compass("compass"), Shield("shield"), Bell("bell"), Battery("battery"), Book("book"),
    Tools("tools"), Moon("moon");

    private var image: ImageBitmap? = null
    @Synchronized fun load(assets: AssetManager): ImageBitmap = image ?: assets
        .open("settings-icons/$asset.icon/Assets/glyph.png").use { requireNotNull(BitmapFactory.decodeStream(it)).asImageBitmap() }
        .also { image = it }
}

@Composable
private fun GlyphImage(glyph: Glyph, large: Boolean) {
    val assets = LocalContext.current.assets
    val image = remember(glyph, assets) { glyph.load(assets) }
    // A light mint ground keeps the original moss strokes visible in the dark theme as well.
    val ground = if (UstcTheme.colors.isDark) LightUstcColors.tonal else Color.Transparent
    Box(Modifier.size(if (large) 38.dp else 26.dp).background(ground, CircleShape), contentAlignment = Alignment.Center) {
        Image(image, contentDescription = null, modifier = Modifier.size(if (large) 36.dp else 24.dp))
    }
}

@Composable
internal fun SettingsGroup(position: SettingsPosition, glyph: Glyph, title: String, footer: String, content: @Composable () -> Unit) {
    val colors = UstcTheme.colors
    val expanded = position.expanded == glyph.name
    val angle by animateFloatAsState(if (expanded) 90f else 0f, tween(210), label = "设置分类箭头")
    Column {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { position.expanded = if (expanded) null else glyph.name }
            .semantics { heading(); stateDescription = if (expanded) "已展开" else "已折叠" }
            .heightIn(min = 57.dp).padding(horizontal = UstcDimens.pageGutter, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphImage(glyph, large = true)
            Text(title, modifier = Modifier.weight(1f), style = UstcTheme.typography.titleMedium, color = colors.onSurface)
            RowChevron(Modifier.rotate(angle))
        }
        AnimatedVisibility(visible = expanded,
            enter = expandVertically(tween(230), expandFrom = Alignment.Top) + fadeIn(tween(170)),
            exit = shrinkVertically(tween(190), shrinkTowards = Alignment.Top) + fadeOut(tween(130))) {
            Column(Modifier.fillMaxWidth().background(colors.surface)) {
                content()
                Text(footer, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 57.dp, end = UstcDimens.pageGutter, top = 4.dp, bottom = 12.dp))
            }
        }
        HorizontalDivider(Modifier.padding(start = UstcDimens.pageGutter), thickness = UstcDimens.hairline, color = colors.hairline)
    }
}

@Composable
internal fun SettingsLink(glyph: Glyph, title: String, value: String? = null, subtitle: String? = null,
                          valueColor: Color? = null, destructive: Boolean = false, onClick: (() -> Unit)? = null) {
    val action = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    SettingsLine(glyph, title, subtitle, action, destructive) {
        if (value != null) Text(value, style = UstcTheme.typography.bodySmall, color = valueColor ?: UstcTheme.colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 144.dp))
        if (onClick != null) cn.edu.ustc.scheduler.ui.components.RowChevron()
    }
}

@Composable
internal fun SettingsSwitch(glyph: Glyph, title: String, checked: Boolean, subtitle: String? = null, change: (Boolean) -> Unit) {
    SettingsLine(glyph, title, subtitle, Modifier.toggleable(checked, role = Role.Switch, onValueChange = change)) {
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SettingsLine(glyph: Glyph, title: String, subtitle: String?, modifier: Modifier,
                         destructive: Boolean = false, trailing: @Composable () -> Unit) {
    val colors = UstcTheme.colors
    Row(Modifier.fillMaxWidth().then(modifier).heightIn(min = 48.dp).padding(start = 22.dp, end = UstcDimens.pageGutter, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphImage(glyph, large = false)
        Column(Modifier.weight(1f)) {
            Text(title, style = UstcTheme.typography.bodyMedium, color = if (destructive) colors.urgent else colors.onSurface)
            if (subtitle != null) Text(subtitle, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        trailing()
    }
}
