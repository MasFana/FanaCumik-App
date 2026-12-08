package com.masfana.fanacumik

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.ComposeViewport
import com.masfana.fanacumik.app.App
import kotlinx.browser.document

private const val ROOT_ID = "compose-root"

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val root = document.getElementById(ROOT_ID) as? org.w3c.dom.HTMLElement ?: document.body
    root?.let {
        ComposeViewport(it) {
            App()
            LaunchedEffect(Unit) {
                // Compose painted its own launch splash; drop the HTML boot layer.
                document.getElementById("boot")?.classList?.add("hidden")
            }
        }
    }
}