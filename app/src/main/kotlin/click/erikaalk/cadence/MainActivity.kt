package click.erikaalk.cadence

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import click.erikaalk.cadence.designsystem.CadenceTheme
import click.erikaalk.cadence.designsystem.CadenceType
import click.erikaalk.cadence.designsystem.cadenceColors
import click.erikaalk.cadence.ui.settings.SettingsScreen
import click.erikaalk.cadence.ui.timetable.TimetableScreen

/**
 * 单 Activity。底栏只有课表和设置两个页面，不加第三个。
 */
class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        setContent {
            CadenceTheme {
                CadenceRoot()
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private enum class Tab(val label: String) {
    TIMETABLE("课表"),
    SETTINGS("设置"),
}

@Composable
private fun CadenceRoot() {
    var tab by remember { mutableStateOf(Tab.TIMETABLE) }
    val colors = cadenceColors

    Scaffold(
        containerColor = colors.background,
        bottomBar = {
            NavigationBar(containerColor = colors.surface) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Text(if (entry == Tab.TIMETABLE) "▦" else "⚙", style = CadenceType.body) },
                        label = { Text(entry.label, style = CadenceType.footnote) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.accent,
                            selectedTextColor = colors.accent,
                            unselectedIconColor = colors.labelSecondary,
                            unselectedTextColor = colors.labelSecondary,
                            indicatorColor = colors.accentSubtle,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                Tab.TIMETABLE -> TimetableScreen(topInset = padding.calculateTopPadding())
                Tab.SETTINGS -> SettingsScreen(topInset = padding.calculateTopPadding())
            }
        }
    }
}
