package com.marslinux.link.ui.link

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marslinux.link.backends.mars.Laptop
import com.marslinux.link.R

@Immutable
data class LinkColors(
    val page: Color,
    val card: Color,
    val accent: Color,
    val onAccent: Color,
    val tonal: Color,
    val onTonal: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val red: Color,
)

val LocalLinkColors = staticCompositionLocalOf { colorsFrom(lightFallback, dark = false) }

private val lightFallback = lightColorScheme(
    primary = Color(0xFF5B43C2),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFE8E3F8),
    onSecondaryContainer = Color(0xFF35277E),
    surfaceContainer = Color(0xFFF2F2F5),
    surfaceContainerLowest = Color.White,
    onSurface = Color(0xFF19181F),
    onSurfaceVariant = Color(0xFF5E5D66),
    error = Color(0xFFCF3434),
)

private val darkFallback = darkColorScheme(
    primary = Color(0xFFCDBDFF),
    onPrimary = Color(0xFF2A1D63),
    secondaryContainer = Color(0xFF2B2740),
    onSecondaryContainer = Color(0xFFE3DBFF),
    surfaceContainer = Color(0xFF19181E),
    surfaceContainerLowest = Color.Black,
    onSurface = Color(0xFFECEAF3),
    onSurfaceVariant = Color(0xFFA8A6B1),
    error = Color(0xFFFF8080),
)

private fun colorsFrom(scheme: ColorScheme, dark: Boolean) = LinkColors(
    page = if (dark) scheme.surfaceContainerLowest else scheme.surfaceContainer,
    card = if (dark) scheme.surfaceContainer else scheme.surfaceContainerLowest,
    accent = scheme.primary,
    onAccent = scheme.onPrimary,
    tonal = scheme.secondaryContainer,
    onTonal = scheme.onSecondaryContainer,
    ink = scheme.onSurface,
    muted = scheme.onSurfaceVariant,
    faint = scheme.onSurface.copy(alpha = 0.08f),
    red = scheme.error,
)

private val typography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontFamily = FontFamily.Default, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Normal),
        headlineMedium = headlineMedium.copy(fontFamily = FontFamily.Default, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal),
        titleLarge = titleLarge.copy(fontFamily = FontFamily.Default, fontSize = 22.sp, fontWeight = FontWeight.Normal),
        titleMedium = titleMedium.copy(fontFamily = FontFamily.Default, fontSize = 16.sp, fontWeight = FontWeight.Medium),
        bodyLarge = bodyLarge.copy(fontFamily = FontFamily.Default, fontSize = 15.sp, lineHeight = 21.sp),
        bodyMedium = bodyMedium.copy(fontFamily = FontFamily.Default, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = bodySmall.copy(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = labelLarge.copy(fontFamily = FontFamily.Default, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun LinkTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> darkFallback
        else -> lightFallback
    }
    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(LocalLinkColors provides colorsFrom(scheme, dark)) {
            Surface(color = LocalLinkColors.current.page, contentColor = scheme.onSurface, content = content)
        }
    }
}

val link: LinkColors
    @Composable get() = LocalLinkColors.current

@Composable
fun Glyph(@DrawableRes icon: Int, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = modifier.size(size))
}

@Composable
fun TonalCircle(@DrawableRes icon: Int, size: Dp, iconSize: Dp) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(link.tonal),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, link.onTonal, size = iconSize)
    }
}

@Composable
fun TopBar(title: String? = null, onBack: (() -> Unit)? = null, tint: Color = link.ink, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_link_back), stringResource(R.string.link_back), tint = tint)
            }
        }
        Text(
            text = title.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 0.dp),
        )
        actions()
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(containerColor = link.accent, contentColor = link.onAccent),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        if (icon != null) {
            Glyph(icon, LocalContentColor.current, size = 20.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = link.accent) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
fun LinkCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(link.card),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
        color = link.muted,
        modifier = Modifier.padding(start = 16.dp, top = 6.dp),
    )
}

@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    titleColor: Color = link.ink,
    @DrawableRes lead: Int? = null,
    wrap: Boolean = false,
    divider: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Column {
        if (divider) HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = link.faint)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (lead != null) Glyph(lead, link.accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = link.muted,
                        maxLines = if (wrap) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
    }
}

@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
        color = link.muted,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 22.dp),
    )
}

@Composable
fun LinkSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(checkedTrackColor = link.accent, checkedThumbColor = link.onAccent),
    )
}

@Composable
fun StatusDot(on: Boolean) {
    Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) link.accent else link.muted.copy(alpha = 0.5f)))
}

@Composable
fun linkedText(laptop: Laptop): String = stringResource(
    when {
        laptop.onCable -> R.string.link_linked_by_cable
        laptop.onBluetooth -> R.string.link_linked_over_bluetooth
        laptop.linked -> R.string.link_linked_over_wifi
        else -> R.string.link_not_nearby
    }
)
