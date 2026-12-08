package com.orihon.yoru.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.orihon.yoru.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads the exact canonical policy packaged by prepare_app_assets.py, without a WebView. */
@Composable
internal fun PrivacyPolicyContent(onSupport: () -> Unit) {
    val assets = LocalContext.current.assets
    val result by produceState<Result<String>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            runCatching { assets.open("privacy-policy.md").bufferedReader(Charsets.UTF_8).use { it.readText() } }
        }
    }
    val policy = result?.getOrNull()
    if (policy == null) {
        Text(
            stringResource(if (result == null) R.string.privacy_policy_loading else R.string.privacy_policy_load_error),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        return
    }

    // The authored document uses headings, paragraphs and one public support link.
    // Present Markdown punctuation as native text, retaining each link's visible URL
    // for selection/copying. The support button uses the existing external-link handler.
    val blocks = remember(policy) { policy.replace("\r\n", "\n").replace('\r', '\n').trim().split(Regex("\\n\\s*\\n")) }
    val markdownLink = remember { Regex("\\[([^]]+)]\\((https://[^)]+)\\)") }
    SelectionContainer {
        Column(Modifier.testTag("privacy_policy_content")) {
            blocks.forEachIndexed { index, block ->
                if (index > 0) Spacer(Modifier.height(16.dp))
                val level = when {
                    block.startsWith("# ") -> 1
                    block.startsWith("## ") -> 2
                    else -> 0
                }
                val text = markdownLink.replace(block.removePrefix("## ").removePrefix("# ")) {
                    "${it.groupValues[1]} (${it.groupValues[2]})"
                }
                Text(
                    text,
                    style = when (level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.bodyMedium
                    },
                    modifier = if (level > 0) Modifier.semantics { heading() } else Modifier,
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = onSupport,
        modifier = Modifier.heightIn(min = 48.dp).testTag("privacy_policy_support")) {
        Text(stringResource(R.string.open_support))
    }
}
