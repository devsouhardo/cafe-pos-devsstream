package com.devsstream.cafepos.testcontrols

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeOutcome
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.ForcedOutcome
import dagger.hilt.android.AndroidEntryPoint
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import kotlinx.coroutines.delay

/** Drives the fake server by hand, through the same hooks as the unit tests. Debug builds only. */
@AndroidEntryPoint
class TestControlsActivity : ComponentActivity() {

    @Inject
    lateinit var server: FakeCafeApi

    @Inject
    lateinit var clock: FakeServerClock

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    Column(
                        Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                        Arrangement.spacedBy(24.dp),
                    ) {
                        ServerTimeControls(clock)
                        FailureControls(server)
                        CatalogControls(server)
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerTimeControls(clock: FakeServerClock) {
    var now by remember { mutableLongStateOf(clock.now()) }
    LaunchedEffect(clock) {
        while (true) {
            now = clock.now()
            delay(250)
        }
    }
    var input by rememberSaveable { mutableStateOf("2026-11-20 15:30:00") }
    val time = parseDhaka(input)

    Section("Server time", formatDhaka(now)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("New time in Dhaka ($TIME_PATTERN)") },
            isError = time == null,
            singleLine = true,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    time?.let(clock::set)
                    now = clock.now()
                },
                enabled = time != null,
            ) { Text("Set time") }
            Button(
                onClick = {
                    clock.reset()
                    now = clock.now()
                },
            ) { Text("Reset time") }
        }
    }
}

@Composable
private fun FailureControls(server: FakeCafeApi) {
    val forced by server.forced.collectAsStateWithLifecycle()
    // Five failed uploads is what turns an order FAILED (TC-16).
    var input by rememberSaveable { mutableStateOf("5") }
    val calls = input.toIntOrNull()?.takeIf { it > 0 }

    Section("Failure mode", describe(forced)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Calls to fail") },
            isError = calls == null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ server.force(FakeOutcome.IO_EXCEPTION, calls) }, enabled = calls != null) {
                Text("Force IOException")
            }
            Button({ server.force(FakeOutcome.HTTP_500_AFTER_SAVE, calls) }, enabled = calls != null) {
                Text("Force HTTP 500 after save")
            }
            Button({ server.force(FakeOutcome.SUCCESS) }) { Text("Never fail") }
            Button({ server.useRandomFailures() }) { Text("Random failures") }
        }
    }
}

@Composable
private fun CatalogControls(server: FakeCafeApi) {
    val version by server.catalogVersion.collectAsStateWithLifecycle()

    Section("Catalog", "Version $version") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ server.useCatalogVersion(1) }, enabled = version != 1) { Text("Use version 1") }
            Button({ server.useCatalogVersion(2) }, enabled = version != 2) { Text("Use version 2") }
            Button({ server.useCatalogVersion(3) }, enabled = version != 3) { Text("Use version 3") }
        }
    }
}

@Composable
private fun Section(title: String, current: String, controls: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(current, style = MaterialTheme.typography.bodyLarge)
        controls()
    }
}

private fun describe(forced: ForcedOutcome?): String = when (forced?.outcome) {
    null -> "Random: 20% IOException, and 10% of posts HTTP 500 after saving"
    FakeOutcome.SUCCESS -> "Never fail"
    FakeOutcome.IO_EXCEPTION -> "IOException, calls left: ${forced.callsLeft}"
    FakeOutcome.HTTP_500_AFTER_SAVE -> "HTTP 500 after saving, posts left: ${forced.callsLeft}"
}

private const val TIME_PATTERN = "yyyy-MM-dd HH:mm:ss"

private fun dhakaFormat() = SimpleDateFormat(TIME_PATTERN, Locale.ROOT).apply {
    timeZone = TimeZone.getTimeZone("Asia/Dhaka")
    isLenient = false
}

private fun formatDhaka(time: Long): String = dhakaFormat().format(Date(time))

private fun parseDhaka(text: String): Long? = try {
    dhakaFormat().parse(text.trim())?.time
} catch (_: ParseException) {
    null
}
