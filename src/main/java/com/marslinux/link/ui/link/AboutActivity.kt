package com.marslinux.link.ui.link

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.marslinux.link.BuildConfig
import com.marslinux.link.R

class AboutActivity : ComponentActivity() {
    private val licence by lazy {
        resources.openRawResource(R.raw.gpl3).bufferedReader().use { it.readText() }
            .split("\n\n")
            .map { paragraph -> paragraph.trim().lines().joinToString(" ", transform = String::trim) }
            .filter(String::isNotEmpty)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LinkTheme {
                var reading by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = reading) { reading = false }
                if (reading) {
                    LicenceScreen(licence, onBack = { reading = false })
                } else {
                    AboutScreen(onBack = ::finish, onLicence = { reading = true })
                }
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onLicence: () -> Unit) {
    Page(stringResource(R.string.link_about), onBack) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LinkCard {
                ListRow(
                    title = stringResource(R.string.mars_app_name),
                    subtitle = stringResource(R.string.link_about_version, BuildConfig.VERSION_NAME),
                )
                Column(
                    Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Notice(stringResource(R.string.link_about_copyright))
                    Notice(stringResource(R.string.link_about_free))
                }
                ListRow(
                    title = stringResource(R.string.link_about_licence),
                    titleColor = link.accent,
                    divider = true,
                    onClick = onLicence,
                )
            }
        }
    }
}

@Composable
private fun LicenceScreen(paragraphs: List<String>, onBack: () -> Unit) {
    Page(stringResource(R.string.link_licence), onBack) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(paragraphs) { Notice(it) }
        }
    }
}

@Composable
private fun Notice(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = link.muted)
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxHeight().widthIn(max = 560.dp)) {
            TopBar(title = title, onBack = onBack)
            content()
        }
    }
}
