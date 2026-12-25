package com.switch2.networktools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.switch2.networktools.ui.DnsBenchScreen
import com.switch2.networktools.ui.MainViewModel
import com.switch2.networktools.ui.SwitchNetworkTheme
import com.switch2.networktools.ui.WifiScanScreen

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SwitchNetworkTheme {
                NetworkToolsApp()
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun NetworkToolsApp(viewModel: MainViewModel = viewModel()) {
    val bench by viewModel.bench.collectAsStateWithLifecycle()
    val wifi by viewModel.wifi.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.refreshNetwork() }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Switch 2 网络检查") },
                actions = {
                    if (bench.isRunning) {
                        TextButton(onClick = viewModel::stopBenchmark) { Text("停止测速") }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    label = { Text("DNS 测速") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("Wi-Fi 检查") },
                )
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            0 -> DnsBenchScreen(
                state = bench,
                viewModel = viewModel,
                modifier = Modifier.padding(innerPadding),
            )
            else -> WifiScanScreen(
                state = wifi,
                viewModel = viewModel,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}
