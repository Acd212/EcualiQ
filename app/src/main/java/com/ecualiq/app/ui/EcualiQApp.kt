package com.ecualiq.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecualiq.app.R
import com.ecualiq.app.data.EqStorage
import com.ecualiq.app.ui.screens.EffectsScreen
import com.ecualiq.app.ui.screens.EqualizerScreen
import com.ecualiq.app.ui.screens.ParametricScreen
import com.ecualiq.app.ui.screens.SettingsScreen
import com.ecualiq.app.ui.screens.VolumeScreen

private enum class EcualiQDestination(
    val label: String,
    @DrawableRes val iconRes: Int,
) {
    Equalizer(label = "Ecualizador", iconRes = R.drawable.ic_nav_eq),
    Parametric(label = "Paramétrico", iconRes = R.drawable.ic_nav_parametric),
    Effects(label = "Efectos", iconRes = R.drawable.ic_nav_effects),
    Volume(label = "Volumen", iconRes = R.drawable.ic_nav_volume),
    Settings(label = "Ajustes", iconRes = R.drawable.ic_nav_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EcualiQApp(onStartCapture: () -> Unit, onStopCapture: () -> Unit) {
    // No se muestra la UI hasta que EqStorage.init() haya cargado los datos,
    // para evitar que el usuario haga cambios que se sobrescriban al cargar.
    val ready by EqStorage.ready.collectAsState()
    if (!ready) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    val destinations = EcualiQDestination.entries

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "EcualiQ",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                destinations.forEachIndexed { index, destination ->
                    NavigationBarItem(
                        selected = selectedIndex == index,
                        onClick = { selectedIndex = index },
                        alwaysShowLabel = true,
                        icon = {
                            Icon(
                                painter = painterResource(id = destination.iconRes),
                                contentDescription = destination.label,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        label = {
                            Text(
                                text = destination.label,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    letterSpacing = 0.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            )
                        },
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (destinations[selectedIndex]) {
            EcualiQDestination.Equalizer -> EqualizerScreen(
                onStartCapture = onStartCapture,
                onStopCapture = onStopCapture,
                modifier = modifier,
            )
            EcualiQDestination.Parametric -> ParametricScreen(modifier = modifier)
            EcualiQDestination.Effects -> EffectsScreen(modifier = modifier)
            EcualiQDestination.Volume -> VolumeScreen(modifier = modifier)
            EcualiQDestination.Settings -> SettingsScreen(modifier = modifier)
        }
    }
}
