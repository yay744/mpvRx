/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.gyrolet.mpvrx.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.gyrolet.mpvrx.ui.liquidglass.playerGlassSurface
import app.gyrolet.mpvrx.ui.liquidglass.playerGlassSurfaceEnabled
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gyrolet.mpvrx.preferences.AiPreferences
import app.gyrolet.mpvrx.preferences.preference.collectAsState
import app.gyrolet.mpvrx.repository.ai.AiService
import app.gyrolet.mpvrx.repository.ai.SubtitleGenerationService
import app.gyrolet.mpvrx.ui.liquidglass.LiquidPillButton
import app.gyrolet.mpvrx.ui.player.PlaybackSession
import app.gyrolet.mpvrx.ui.player.PlayerViewModel
import app.gyrolet.mpvrx.ui.player.VoicePlaybackPlan
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gyrolet.mpvrx.R
import app.gyrolet.mpvrx.preferences.PlayerButton
import app.gyrolet.mpvrx.preferences.getPlayerButtonLabel
import app.gyrolet.mpvrx.ui.icons.Icon
import app.gyrolet.mpvrx.ui.icons.Icons
import app.gyrolet.mpvrx.ui.player.controls.components.LocalBorderlessPlayerControls
import app.gyrolet.mpvrx.ui.player.controls.components.panels.PlaybackPanel
import app.gyrolet.mpvrx.ui.player.controls.components.panels.PlaybackPanelHeader
import app.gyrolet.mpvrx.ui.player.controls.components.tvFocusGroup
import app.gyrolet.mpvrx.ui.player.controls.components.tvFocusHighlight
import app.gyrolet.mpvrx.ui.theme.AppConnectedControlShapeTokens
import app.gyrolet.mpvrx.ui.theme.AppMotion
import app.gyrolet.mpvrx.ui.theme.ConnectedLayout
import app.gyrolet.mpvrx.ui.theme.controlColor
import app.gyrolet.mpvrx.ui.theme.rememberConnectedShape
import app.gyrolet.mpvrx.ui.theme.spacing
import app.gyrolet.mpvrx.ui.utils.rememberAppHaptics

@Composable
internal fun PlayerControlDrawer(
  viewModel: PlayerViewModel,
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  controlsVisible: Boolean,
  panelVisible: Boolean,
  onPanelVisibilityChanged: (Boolean) -> Unit,
  safeAreaWindow: Boolean,
  renderButton: @Composable (PlayerButton) -> Unit,
) {
  val reducedMotion = AppMotion.playerReducedMotion()
  val clickEvent = LocalPlayerButtonsClickEvent.current
  val openPanel = {
    if (controlsVisible && buttons.isNotEmpty() && !panelVisible) {
      clickEvent()
      onPanelVisibilityChanged(true)
    }
  }
  val closePanel = { onPanelVisibilityChanged(false) }
  BackHandler(enabled = panelVisible, onBack = closePanel)

  Box(
    Modifier.fillMaxSize().windowInsetsPadding(
      if (safeAreaWindow) WindowInsets.safeDrawing else WindowInsets.navigationBars,
    ),
  ) {
    AnimatedVisibility(
      visible = controlsVisible && buttons.isNotEmpty() && !panelVisible,
      modifier = Modifier.align(AbsoluteAlignment.CenterRight),
      enter =
        if (reducedMotion) {
          fadeIn(animationSpec = tween(90))
        } else {
          fadeIn(animationSpec = AppMotion.Effect.Alpha) +
            slideInHorizontally(
              animationSpec =
                spring(
                  dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
                  stiffness = AppMotion.Spatial.Expressive.stiffness,
                ),
            ) { it / 2 }
        },
      exit =
        if (reducedMotion) {
          fadeOut(animationSpec = tween(70))
        } else {
          fadeOut(animationSpec = AppMotion.Effect.Alpha) +
            slideOutHorizontally(
              animationSpec =
                spring(
                  dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
                  stiffness = AppMotion.Spatial.Standard.stiffness,
                ),
            ) { it / 2 }
        },
    ) {
      PlayerControlEdgeHandle(
        enabled = controlsVisible,
        onOpen = openPanel,
      )
    }

    AnimatedVisibility(
      visible = panelVisible,
      modifier = Modifier.fillMaxSize(),
      enter = fadeIn(tween(if (reducedMotion) 90 else 250)),
      exit = fadeOut(tween(if (reducedMotion) 70 else 200)),
    ) {
      PlayerControlPanel(
        viewModel = viewModel,
        visible = panelVisible,
        buttons = buttons,
        activeButtons = activeButtons,
        renderButton = renderButton,
        onDismissRequest = closePanel,
      )
    }
  }
}

@Composable
internal fun PlayerControlEdgeHandle(
  enabled: Boolean,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val haptic = rememberAppHaptics()
  val interactionSource = remember { MutableInteractionSource() }
  val thresholdPx = with(density) { EdgePullThreshold.toPx() }
  val maxPullPx = with(density) { EdgePullMaximum.toPx() }
  var pullDistancePx by remember { mutableFloatStateOf(0f) }
  val animatedPull by
    animateFloatAsState(
      targetValue = pullDistancePx,
      animationSpec =
        spring(
          dampingRatio = 0.9f,
          stiffness = 900f,
        ),
      label = "PlayerDrawerEdgePull",
    )
  val pullProgress = (animatedPull / thresholdPx).coerceIn(0f, 1f)

  Box(
    modifier =
      modifier
        .width(EdgeTouchWidth)
        .fillMaxHeight(EDGE_TOUCH_HEIGHT_FRACTION)
        .pointerInput(enabled, thresholdPx, maxPullPx) {
          if (!enabled) return@pointerInput
          var thresholdReached = false
          detectHorizontalDragGestures(
            onDragStart = {
              thresholdReached = false
              pullDistancePx = 0f
            },
            onDragCancel = {
              pullDistancePx = 0f
            },
            onDragEnd = {
              pullDistancePx = 0f
            },
            onHorizontalDrag = { change, dragAmount ->
              val directedDelta = -dragAmount
              if (directedDelta > 0f || pullDistancePx > 0f) {
                change.consume()
                val resistance =
                  if (pullDistancePx >= thresholdPx && directedDelta > 0f) {
                    0.24f
                  } else {
                    1f
                  }
                pullDistancePx =
                  (pullDistancePx + directedDelta * resistance).coerceIn(0f, maxPullPx)
                if (!thresholdReached && pullDistancePx >= thresholdPx) {
                  thresholdReached = true
                  haptic.tick()
                  onOpen()
                } else if (thresholdReached && pullDistancePx < thresholdPx * 0.82f) {
                  thresholdReached = false
                }
              }
            },
          )
        }.clickable(
          enabled = enabled,
          interactionSource = interactionSource,
          indication = null,
          onClick = onOpen,
        ),
    contentAlignment = AbsoluteAlignment.CenterRight,
  ) {
    Icon(
      imageVector = Icons.RoundedFilled.ChevronLeft,
      contentDescription = stringResource(R.string.player_sheets_more_title),
      tint = controlColor,
      modifier =
        Modifier
          .padding(end = 4.dp)
          .size(28.dp)
          .graphicsLayer {
            translationX = -animatedPull * 0.72f
            scaleX = 1f + pullProgress * 0.16f
            scaleY = 1f + pullProgress * 0.16f
          },
    )
  }
}

@Composable
private fun PlayerControlPanel(
  viewModel: PlayerViewModel,
  visible: Boolean,
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  renderButton: @Composable (PlayerButton) -> Unit,
  onDismissRequest: () -> Unit,
) {
  val parentClickEvent = LocalPlayerButtonsClickEvent.current
  val parentClickEventCurrent by rememberUpdatedState(parentClickEvent)

  PlaybackPanel(
    onDismissRequest = onDismissRequest,
    modifier = Modifier.fillMaxSize(),
    // Wider rail so every drawer button fits in a 4-column grid without scrolling.
    maxPanelWidth = 640.dp,
    header = { PlayerControlPanelHeader(onDismissRequest, viewModel, visible) },
  ) {
    CompositionLocalProvider(
      LocalBorderlessPlayerControls provides true,
      LocalPlayerButtonsClickEvent provides {
        onDismissRequest()
        parentClickEventCurrent()
      },
    ) {
      PlayerControlPanelContent(
        buttons = buttons,
        activeButtons = activeButtons,
        renderButton = renderButton,
      )
    }
  }
}

@Composable
private fun PlayerControlPanelHeader(onDismissRequest: () -> Unit, viewModel: PlayerViewModel, visible: Boolean) {
  val preferences = koinInject<AiPreferences>()
  val enabled by preferences.enabled.collectAsState()
  val voice by preferences.voiceControls.collectAsState()
  var showVoice by remember { mutableStateOf(false) }
  if (visible && enabled && voice && showVoice) {
    VoiceControls(viewModel, preferences, onClose = { showVoice = false }, onSuccess = {
      showVoice = false
      onDismissRequest()
    })
  }
  PlaybackPanelHeader(
    title = stringResource(R.string.pref_player_controls_drawer_title),
    actions = {
      if (enabled && voice) {
        LiquidPillButton(onClick = { showVoice = true }, height = 48.dp, horizontalPadding = 12.dp) {
          Icon(imageVector = Icons.RoundedFilled.Mic, contentDescription = stringResource(R.string.voice_controls),
            tint = controlColor, modifier = Modifier.size(24.dp))
        }
      }
    },
    onDismissRequest = onDismissRequest,
  )
}

@Composable
private fun PlayerControlPanelContent(
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  renderButton: @Composable (PlayerButton) -> Unit,
) {
  // A weighted grid never wraps because of density, font scale, or icon sizes. The column
  // count follows the (widened) panel width so all buttons fit without scrolling; fixed
  // rows preserve control order and the final row never stretches missing cells.
  val screenHeight = LocalConfiguration.current.screenHeightDp.dp
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columnCount = if (maxWidth >= 480.dp) 4 else PANEL_COLUMN_COUNT
    val rowCount = ((buttons.size + columnCount - 1) / columnCount).coerceAtLeast(1)
    val tileHeight = ((screenHeight - 160.dp) / rowCount.toFloat()).coerceIn(64.dp, 104.dp)

    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 20.dp)
          .tvFocusGroup(),
      verticalArrangement = Arrangement.spacedBy(AppConnectedControlShapeTokens.spacing),
    ) {
      buttons.chunked(columnCount).forEachIndexed { rowIndex, rowButtons ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(AppConnectedControlShapeTokens.spacing),
        ) {
          rowButtons.forEachIndexed { columnIndex, button ->
            PlayerControlTile(
              button = button,
              active = button in activeButtons,
              renderButton = renderButton,
              tileHeight = tileHeight,
              shape =
                rememberConnectedShape(
                  index = rowIndex * columnCount + columnIndex,
                  itemCount = buttons.size,
                  layout = ConnectedLayout.Grid,
                  columns = columnCount,
                  tokens = AppConnectedControlShapeTokens,
                ),
              modifier = Modifier.weight(1f),
            )
          }
          repeat(columnCount - rowButtons.size) {
            Spacer(Modifier.weight(1f))
          }
        }
      }
    }
  }
}

@Composable
private fun PlayerControlTile(
  button: PlayerButton,
  active: Boolean,
  renderButton: @Composable (PlayerButton) -> Unit,
  tileHeight: Dp,
  shape: Shape,
  modifier: Modifier = Modifier,
) {
  val compact = tileHeight < 88.dp
  val containerColor by
    animateColorAsState(
      targetValue =
        if (active) {
          MaterialTheme.colorScheme.primaryContainer
        } else {
          MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
        },
      animationSpec = tween(durationMillis = 180),
      label = "PlayerControlTileContainer",
    )
  val contentColor by
    animateColorAsState(
      targetValue =
        if (active) {
          MaterialTheme.colorScheme.onPrimaryContainer
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
      animationSpec = tween(durationMillis = 180),
      label = "PlayerControlTileContent",
    )

  Surface(
    modifier =
      modifier
        .tvFocusHighlight(shape, focusedScale = 1.02f)
        .height(tileHeight),
    shape = shape,
    color = containerColor,
    contentColor = contentColor,
    tonalElevation = if (active) 2.dp else 0.dp,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(horizontal = 2.dp, vertical = if (compact) 2.dp else 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Box(
        modifier =
          Modifier
            .size(if (compact) 44.dp else 56.dp)
            .graphicsLayer {
              scaleX = if (compact) 1f else PANEL_ICON_SCALE
              scaleY = if (compact) 1f else PANEL_ICON_SCALE
            },
        contentAlignment = Alignment.Center,
      ) {
        renderButton(button)
      }
      Spacer(Modifier.height(if (compact) 0.dp else 4.dp))
      Text(
        text = getPlayerButtonLabel(button),
        maxLines = if (compact) 1 else 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

private val EdgeTouchWidth = 48.dp
private val EdgePullThreshold = 64.dp
private val EdgePullMaximum = 92.dp
private const val PANEL_ICON_SCALE = 1.24f
private const val EDGE_TOUCH_HEIGHT_FRACTION = 0.34f
private const val PANEL_COLUMN_COUNT = 3

@Composable
private fun VoiceControls(
  viewModel: PlayerViewModel,
  preferences: AiPreferences,
  onClose: () -> Unit,
  onSuccess: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val speech = koinInject<SubtitleGenerationService>()
  val ai = koinInject<AiService>()
  val generation = remember { PlaybackSession.state.value.generation }
  var busy by remember { mutableStateOf(false) }
  var send by remember { mutableStateOf(false) }
  var message by remember { mutableIntStateOf(R.string.voice_hint) }
  var transcript by remember { mutableStateOf("") }
  val levels = remember { androidx.compose.runtime.mutableStateListOf<Float>() }
  var foreground by remember { mutableStateOf(true) }
  val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted && foreground) busy = true else message = R.string.voice_mic_error
  }
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) {
        foreground = false
        onClose()
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  LaunchedEffect(busy) {
    if (!busy) return@LaunchedEffect
    val playing = viewModel.paused == false
    var file: File? = null
    var restore = playing
    try {
      if (!PlaybackSession.isCurrentGeneration(generation)) return@LaunchedEffect
      if (playing) viewModel.pause()
      levels.clear()
      message = R.string.voice_listening
      val recording = File.createTempFile("voice-", ".m4a", context.cacheDir)
      file = recording
      val detected = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        val recorder = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
          recorder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
          recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
          recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
          recorder.setAudioSamplingRate(16000)
          recorder.setAudioEncodingBitRate(64000)
          recorder.setOutputFile(recording.absolutePath)
          recorder.prepare()
          currentCoroutineContext().ensureActive()
          recorder.start()
          var speechTicks = 0
          var quietTicks = 0
          for (tick in 1..120) {
            delay(100)
            val amplitude = recorder.maxAmplitude
            withContext(Dispatchers.Main) {
              if (levels.size == 36) levels.removeAt(0)
              levels.add(kotlin.math.sqrt(amplitude / 18000f).coerceIn(0.08f, 1f))
            }
            if (amplitude > 600) {
              speechTicks++
              quietTicks = 0
            } else {
              quietTicks++
            }
            if (send || (speechTicks >= 2 && quietTicks >= 14)) break
          }
          recorder.stop()
          speechTicks >= 2
        } finally {
          recorder.release()
        }
      }
      if (!detected) {
        message = R.string.voice_empty
        return@LaunchedEffect
      }
      if (!foreground || !preferences.enabled.get() || !preferences.voiceControls.get()) return@LaunchedEffect
      message = R.string.voice_wait
      val plan = withTimeoutOrNull(45000L) {
        transcript = withContext(Dispatchers.IO) { speech.transcribe(recording, null).getOrThrow().text.trim() }
        if (transcript.isBlank()) return@withTimeoutOrNull null
        message = R.string.voice_thinking
        ai.voicePlan(transcript)
      } ?: error("No voice response")
      currentCoroutineContext().ensureActive()
      val commands = VoicePlaybackPlan.parse(plan)
      if (foreground && commands != null && viewModel.applyVoicePlan(commands, generation)) {
        restore = playing && commands.play == null
        android.widget.Toast.makeText(context, transcript, android.widget.Toast.LENGTH_SHORT).show()
        onSuccess()
      } else {
        message = R.string.voice_invalid
      }
    } catch (error: Exception) {
      currentCoroutineContext().ensureActive()
      message = if (message == R.string.voice_listening) R.string.voice_mic_error else R.string.voice_error
    } finally {
      file?.delete()
      if (restore && foreground && PlaybackSession.isCurrentGeneration(generation)) viewModel.unpause(false)
      busy = false
    }
  }
  val glass = playerGlassSurfaceEnabled()
  val surface = MaterialTheme.colorScheme.surfaceContainerHigh
  val shape = MaterialTheme.shapes.extraLarge
  AlertDialog(
    // A dialog has a separate Android window, so use the non-sampling glass treatment.
    modifier = Modifier.playerGlassSurface(null, shape, surface, enabled = glass),
    containerColor = if (glass) androidx.compose.ui.graphics.Color.Transparent else surface,
    shape = shape,
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.voice_controls)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(message))
        if (!busy) {
          Text(stringResource(R.string.voice_privacy, preferences.sttProvider.get().displayName,
            preferences.provider.get().displayName), style = MaterialTheme.typography.bodySmall)
        }
        if (busy && message == R.string.voice_listening) {
          val color = MaterialTheme.colorScheme.primary
          Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val step = size.width / 36
            levels.forEachIndexed { index, value ->
              val x = (index + 0.5f) * step
              val half = value * size.height * 0.44f
              drawLine(color, center.copy(x = x, y = center.y - half), center.copy(x = x, y = center.y + half),
                strokeWidth = step * 0.55f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
          }
        }
        if (transcript.isNotBlank()) Text(transcript, maxLines = 3, overflow = TextOverflow.Ellipsis)
      }
    },
    confirmButton = {
      if (!busy) {
        TextButton(onClick = {
          send = false
          transcript = ""
          val textProvider = preferences.provider.get()
          val speechProvider = preferences.sttProvider.get()
          val custom = app.gyrolet.mpvrx.preferences.AiProvider.CUSTOM_OPENAI
          if ((textProvider != custom && ai.getApiKey(textProvider).isBlank()) ||
            (speechProvider != custom && ai.getApiKey(speechProvider).isBlank()) ||
            preferences.selectedModelFor(textProvider).get().isBlank() ||
            (speechProvider == custom && preferences.sttModelFor(custom).get().isBlank())
          ) {
            message = R.string.voice_error
          } else {
            permission.launch(android.Manifest.permission.RECORD_AUDIO)
          }
        }) { Text(stringResource(R.string.voice_start)) }
      } else if (message == R.string.voice_listening) {
        TextButton(onClick = { send = true }) { Text(stringResource(R.string.voice_send)) }
      }
    },
    dismissButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) } },
  )
}
