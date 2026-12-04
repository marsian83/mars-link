package org.kde.kdeconnect.ui.link

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.backends.mars.clipboard.Clip

private val marstop = Laptop("marstop-key", "marstop", "cable", "", null)
private val riyabook = Laptop("riyabook-key", "riyabook", null, "", null)
private val noSwitches = Switches(can = { _, _ -> true }, allow = { _, _, _ -> })

@Preview(name = "Welcome", widthDp = 400, heightDp = 860)
@Preview(name = "Welcome dark", widthDp = 400, heightDp = 860, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun WelcomePreview() = LinkTheme { Welcome {} }

@Preview(name = "Home", widthDp = 400, heightDp = 860)
@Preview(name = "Home dark", widthDp = 400, heightDp = 860, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Home tablet", widthDp = 1280, heightDp = 800)
@Composable
fun HomePreview() = LinkTheme {
    HomeScreen(listOf(marstop), marstop, Clip.Text("https://github.com/any1/wlvncc/pull/79"), emptyMap(), {}, {}, {}, {}, {})
}

@Preview(name = "Home, not nearby", widthDp = 400, heightDp = 860)
@Composable
fun HomeApartPreview() = LinkTheme {
    HomeScreen(listOf(riyabook), riyabook, Clip.Empty, emptyMap(), {}, {}, {}, {}, {})
}

@Preview(name = "Home, two laptops", widthDp = 400, heightDp = 860)
@Composable
fun HomeTwoPreview() = LinkTheme {
    HomeScreen(listOf(marstop, riyabook), marstop, Clip.Hidden, mapOf(riyabook.key to Look.Looking), {}, {}, {}, {}, {})
}

@Preview(name = "Settings", widthDp = 400, heightDp = 860)
@Preview(name = "Settings dark", widthDp = 400, heightDp = 860, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun SettingsPreview() = LinkTheme {
    SettingsScreen(listOf(marstop), noSwitches, { 1_795_600_000_000L }, {}, {}, {})
}

@Preview(name = "Unpair", widthDp = 400, heightDp = 860)
@Composable
fun UnpairPreview() = LinkTheme {
    SettingsScreen(listOf(marstop), noSwitches, { null }, {}, {}, {}, asking = marstop)
}

@Preview(name = "Scanner", widthDp = 400, heightDp = 860)
@Composable
fun ScanPreview() = LinkTheme {
    ScanScreen(true, false, false, {}, {}, {}, {}) { FakeCamera() }
}

@Preview(name = "Scanner from a link", widthDp = 400, heightDp = 860)
@Composable
fun ScanLinkPreview() = LinkTheme {
    ScanScreen(true, false, true, {}, {}, {}, {}) { FakeCamera() }
}

@Preview(name = "Waiting", widthDp = 400, heightDp = 860)
@Composable
fun WaitingPreview() = LinkTheme { WaitingScreen("Galaxy Tab S10", false) {} }

@Preview(name = "Linked", widthDp = 400, heightDp = 860)
@Preview(name = "Linked dark", widthDp = 400, heightDp = 860, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun LinkedPreview() = LinkTheme { LinkedScreen("marstop") {} }

@Composable
private fun FakeCamera() = Box(
    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2C2F3C), Color(0xFF15161C)))),
)
