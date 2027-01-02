package me.ghui.v2er.v3.feature.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Share
import me.ghui.v2er.v3.core.ui.icon.V2erIcons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.EmptyState
import kotlin.math.abs

@Composable
fun GalleryScreen(
    imageUrls: List<String>,
    initialIndex: Int = 0,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (imageUrls.isEmpty()) {
        Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                EmptyState(
                    message = "没有可预览的图片",
                    actionLabel = "返回",
                    onAction = onBack,
                )
            }
        }
        return
    }

    val safeInitial = initialIndex.coerceIn(0, imageUrls.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { imageUrls.size })
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    var showControls by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var isSharing by remember { mutableStateOf(false) }
    var dismissProgress by remember { mutableFloatStateOf(0f) }

    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val window = (context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val prevLightStatusBars = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = false
        onDispose {
            if (prevLightStatusBars != null) {
                controller.isAppearanceLightStatusBars = prevLightStatusBars
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .drawBehind {
                    val alpha = (1f - dismissProgress * 0.7f).coerceIn(0.25f, 1f)
                    drawRect(Color.Black.copy(alpha = alpha))
                },
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                ZoomableGalleryImage(
                    imageUrl = imageUrls[page],
                    isCurrentPage = pagerState.settledPage == page,
                    onToggleControls = { showControls = !showControls },
                    onDismissProgressChange = { dismissProgress = it },
                    onDismiss = onBack,
                )
            }

            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.65f),
                                    Color.Transparent,
                                ),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "返回",
                                tint = Color.White,
                            )
                        }
                        if (imageUrls.size > 1) {
                            Text(
                                text = "${pagerState.currentPage + 1} / ${imageUrls.size}",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val currentUrl = imageUrls[pagerState.currentPage]
                        IconButton(
                            enabled = !isSaving,
                            onClick = {
                                isSaving = true
                                coroutineScope.launch {
                                    GalleryImageHelper.saveImageToGallery(context, currentUrl)
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("已保存到相册 Pictures/V2er")
                                        }
                                        .onFailure { err ->
                                            snackbarHostState.showSnackbar(err.message ?: "保存失败")
                                        }
                                    isSaving = false
                                }
                            },
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = V2erIcons.Download,
                                    contentDescription = "保存到相册",
                                    tint = Color.White,
                                )
                            }
                        }

                        IconButton(
                            enabled = !isSharing,
                            onClick = {
                                isSharing = true
                                coroutineScope.launch {
                                    GalleryImageHelper.createShareIntent(context, currentUrl)
                                        .onSuccess { chooserIntent ->
                                            runCatching { context.startActivity(chooserIntent) }
                                                .onFailure {
                                                    snackbarHostState.showSnackbar("无法打开系统分享")
                                                }
                                        }
                                        .onFailure { err ->
                                            snackbarHostState.showSnackbar(err.message ?: "分享失败")
                                        }
                                    isSharing = false
                                }
                            },
                        ) {
                            if (isSharing) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = "分享图片",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableGalleryImage(
    imageUrl: String,
    isCurrentPage: Boolean,
    onToggleControls: () -> Unit,
    onDismissProgressChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val dismissThresholdPx = with(LocalDensity.current) { 150.dp.toPx() }

    var scale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var offset by remember(imageUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var verticalDragOffset by remember(imageUrl) { mutableFloatStateOf(0f) }

    androidx.compose.runtime.LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    fun clampOffset(candidate: Offset, currentScale: Float): Offset {
        if (currentScale <= 1f) return Offset.Zero
        val maxX = (containerSize.width * (currentScale - 1f)) / 2f
        val maxY = (containerSize.height * (currentScale - 1f)) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(imageUrl) {
                detectTapGestures(
                    onTap = { onToggleControls() },
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val targetOffset = Offset(
                                x = (centerX - tapOffset.x) * (targetScale - 1f),
                                y = (centerY - tapOffset.y) * (targetScale - 1f),
                            )
                            scale = targetScale
                            offset = clampOffset(targetOffset, targetScale)
                        }
                    },
                )
            }
            .pointerInput(imageUrl) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var isDismissDragging = false
                    var dragStartDecided = false
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 5f)
                            scale = newScale
                            offset = clampOffset(offset + panChange, newScale)
                            verticalDragOffset = 0f
                            onDismissProgressChange(0f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressedCount == 1) {
                            val pan = event.calculatePan()
                            if (scale > 1.01f) {
                                val prevX = offset.x
                                val nextOffset = clampOffset(offset + pan, scale)
                                val horizontalMoved = abs(nextOffset.x - prevX) > 0.5f
                                val verticalDominant = abs(pan.y) > abs(pan.x)
                                offset = nextOffset
                                if (horizontalMoved || verticalDominant) {
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } else {
                                if (!dragStartDecided && (abs(pan.x) > 4f || abs(pan.y) > 4f)) {
                                    dragStartDecided = true
                                    isDismissDragging = pan.y > 0f && abs(pan.y) > abs(pan.x) * 1.2f
                                }
                                if (isDismissDragging) {
                                    verticalDragOffset = (verticalDragOffset + pan.y).coerceAtLeast(0f)
                                    onDismissProgressChange(
                                        (verticalDragOffset / dismissThresholdPx).coerceIn(0f, 1f),
                                    )
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (isDismissDragging) {
                        if (verticalDragOffset >= dismissThresholdPx) {
                            onDismissProgressChange(0f)
                            onDismiss()
                        } else {
                            verticalDragOffset = 0f
                            onDismissProgressChange(0f)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val imageRequest = remember(imageUrl, context) {
            ImageRequest.Builder(context)
                .data(imageUrl)
                .crossfade(true)
                .build()
        }
        SubcomposeAsyncImage(
            model = imageRequest,
            contentDescription = "图片预览",
            contentScale = ContentScale.Fit,
            loading = {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(32.dp),
                )
            },
            error = {
                Text(
                    text = "图片加载失败",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y + verticalDragOffset
                },
        )
    }
}
