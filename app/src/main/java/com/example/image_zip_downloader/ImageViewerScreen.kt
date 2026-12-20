package com.example.image_zip_downloader

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Wires [ImageViewerScreen] to [MainViewModel]. */
@Composable
fun ImageViewerRoute(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    ImageViewerScreen(
        state = ImageViewerState(
            title = viewModel.viewerTitle,
            images = viewModel.viewerImages,
            isLoading = viewModel.isLoadingViewer,
            error = viewModel.viewerError
        ),
        onBack = viewModel::closeViewer,
        modifier = modifier
    )
}

data class ImageViewerState(
    val title: String = "",
    val images: List<Uri> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

/**
 * Full-screen page viewer laid out right-to-left like a manga: tapping the left half
 * goes to the next page and the right half to the previous one. Swiping follows the
 * same direction (drag the page to the right to reveal the next one). A slider at the
 * bottom shows the position (first page at the right end) and jumps to the dragged page.
 *
 * [imageContent] renders one page; tests replace it to avoid real image loading.
 */
@Composable
fun ImageViewerScreen(
    state: ImageViewerState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    imageContent: @Composable (Uri) -> Unit = { uri ->
        AsyncImage(
            model = uri,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
) {
    BackHandler(onBack = onBack)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            state.isLoading -> CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.Center)
                    .testTag(ImageViewerTags.LOADING)
            )

            state.error != null -> Text(
                state.error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
            )

            state.images.isEmpty() -> Text(
                "No images found",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )

            else -> {
                val pagerState = rememberPagerState { state.images.size }
                val scope = rememberCoroutineScope()

                HorizontalPager(
                    state = pagerState,
                    reverseLayout = true,
                    key = { it },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(ImageViewerTags.PAGER)
                        .pointerInput(pagerState) {
                            detectTapGestures { offset ->
                                val target = if (offset.x < size.width / 2f) {
                                    pagerState.currentPage + 1
                                } else {
                                    pagerState.currentPage - 1
                                }
                                if (target in 0 until pagerState.pageCount) {
                                    scope.launch { pagerState.animateScrollToPage(target) }
                                }
                            }
                        }
                ) { page ->
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        imageContent(state.images[page])
                    }
                }

                // Page under the finger while dragging; null when the bar follows the pager.
                var seekPage by remember { mutableStateOf<Int?>(null) }
                val shownPage = seekPage ?: pagerState.currentPage

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        "${shownPage + 1} / ${state.images.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.testTag(ImageViewerTags.PAGE_INDICATOR)
                    )
                    if (state.images.size > 1) {
                        PageSeekBar(
                            page = shownPage,
                            pageCount = state.images.size,
                            onSeek = { target ->
                                seekPage = target
                                if (target != pagerState.currentPage) {
                                    scope.launch { pagerState.scrollToPage(target) }
                                }
                            },
                            onSeekFinished = { seekPage = null },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(ImageViewerTags.PAGE_SLIDER)
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 8.dp)
        ) {
            TextButton(onClick = onBack) { Text("< Back", color = Color.White) }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                state.title,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Page bar laid out right-to-left like the pages: the first page sits at the right end.
 * Touching or dragging anywhere on it seeks to the page under the finger.
 */
@Composable
private fun PageSeekBar(
    page: Int,
    pageCount: Int,
    onSeek: (Int) -> Unit,
    onSeekFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lastIndex = pageCount - 1
    val thumbRadius = 10.dp
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnSeekFinished by rememberUpdatedState(onSeekFinished)

    Canvas(
        modifier = modifier
            .height(40.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = page.toFloat(),
                    range = 0f..lastIndex.toFloat(),
                    steps = (lastIndex - 1).coerceAtLeast(0)
                )
                setProgress { value ->
                    currentOnSeek(value.roundToInt().coerceIn(0, lastIndex))
                    currentOnSeekFinished()
                    true
                }
            }
            .pointerInput(lastIndex) {
                val inset = thumbRadius.toPx()
                fun pageAt(x: Float): Int {
                    val track = (size.width - 2 * inset).coerceAtLeast(1f)
                    val fraction = ((size.width - inset - x) / track).coerceIn(0f, 1f)
                    return (fraction * lastIndex).roundToInt()
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    currentOnSeek(pageAt(down.position.x))
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            currentOnSeek(pageAt(change.position.x))
                        }
                    } finally {
                        currentOnSeekFinished()
                    }
                }
            }
    ) {
        val inset = thumbRadius.toPx()
        val centerY = size.height / 2
        val startX = size.width - inset
        val endX = inset
        val thumbX = startX - (startX - endX) * page / lastIndex
        val stroke = 4.dp.toPx()
        drawLine(Color.White.copy(alpha = 0.3f), Offset(startX, centerY), Offset(endX, centerY), stroke, StrokeCap.Round)
        drawLine(Color.White, Offset(startX, centerY), Offset(thumbX, centerY), stroke, StrokeCap.Round)
        drawCircle(Color.White, inset, Offset(thumbX, centerY))
    }
}

/** Test tags for [ImageViewerScreen] UI tests. */
object ImageViewerTags {
    const val PAGER = "image_viewer_pager"
    const val PAGE_INDICATOR = "image_viewer_page_indicator"
    const val PAGE_SLIDER = "image_viewer_page_slider"
    const val LOADING = "image_viewer_loading"
}
