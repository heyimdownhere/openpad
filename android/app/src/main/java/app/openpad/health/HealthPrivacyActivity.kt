// Shown by Health Connect when the user asks why OpenPad wants access
// (required for the permission dialog to appear at all).
package app.openpad.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openpad.data.Prefs
import app.openpad.ui.OpenPadTheme
import app.openpad.ui.PadButton
import app.openpad.ui.palFor

class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val theme = Prefs(this).theme
        setContent {
            val pal = palFor(theme)
            OpenPadTheme(pal) {
                Column(Modifier.fillMaxSize().background(pal.bg).safeDrawingPadding().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("OpenPad and Health Connect", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("OpenPad has no internet access. Nothing it reads or writes leaves this phone.")
                    Text("Write: after each treadmill walk, OpenPad saves a walking session with its steps, distance, calories and time, so your other health apps can show it.")
                    Text("Read: your latest weight, to work out walk calories; and, only when sync is On, today's total steps for the daily goal bar. Nothing else is read.")
                    Text("Turn it off any time in OpenPad → Settings → Health Connect, or remove access in Health Connect.", color = pal.dim)
                    PadButton("Close", { finish() }, bg = pal.accent, fg = pal.onAccent)
                }
            }
        }
    }
}
