package io.github.wahdanz.loypixel.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.wahdanz.loypixel.R
import io.github.wahdanz.loypixel.display.DisplayController

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(140.dp))
            Text("LOY Pixel", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Your pixels. Your rules.", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
            if (page == 0) {
                Text(
                    "Control your 64x64 Bluetooth pixel display straight from this phone. No computer, no server, " +
                        "no internet and no account: everything stays on your phone and your display.",
                    textAlign = TextAlign.Center,
                )
                Button(onClick = { page = 1 }, modifier = Modifier.fillMaxWidth()) { Text("Get started") }
            } else {
                PermissionStep(onDone)
            }
        }
    }
}

@Composable
private fun PermissionStep(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(BlePermissions.granted(ctx)) }
    var denied by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = BlePermissions.granted(ctx)
        denied = !granted
        blocked = !granted && ctx.findActivity()?.let { a -> BlePermissions.permanentlyDenied(a) } == true
    }
    Text("Bluetooth access", style = MaterialTheme.typography.titleLarge)
    Text(
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            "LOY Pixel needs \"Nearby devices\" to find your display and talk to it over Bluetooth LE. " +
                "It never uses this to work out where you are."
        } else {
            "On this Android version, finding Bluetooth LE devices requires the Location permission. " +
                "LOY Pixel only uses it to scan for your display, never to locate you. Location services must be on while scanning."
        },
        textAlign = TextAlign.Center,
    )
    when {
        granted -> {
            Text("Bluetooth access granted.", color = MaterialTheme.colorScheme.secondary)
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
        }
        blocked -> {
            Text(
                "Bluetooth access is turned off for LOY Pixel. Open the app settings, tap Permissions and allow it. " +
                    "You can still use the simulator without it.",
                color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
            )
            Button(onClick = { BlePermissions.openAppSettings(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Open app settings") }
            TextButton(onClick = { granted = BlePermissions.granted(ctx); if (granted) blocked = false }) { Text("I allowed it, check again") }
        }
        else -> {
            if (denied) {
                Text("Without it LOY Pixel cannot find your display. You can ask again or try the simulator.", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Button(onClick = { launcher.launch(BlePermissions.required) }, modifier = Modifier.fillMaxWidth()) { Text("Allow Bluetooth") }
        }
    }
    TextButton(onClick = {
        onDone()
        DisplayController.connectDemo()
    }) { Text("Skip for now and try the simulator") }
}
