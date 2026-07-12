// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.ComposeView
import helium314.keyboard.latin.utils.Theme

class ClipboardManagerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = ComposeView(this)
        setContentView(view)
        view.setContent { Theme { Surface { ClipboardManagerRoute(onBack = ::finish) } } }
        enableEdgeToEdge()
    }
}
