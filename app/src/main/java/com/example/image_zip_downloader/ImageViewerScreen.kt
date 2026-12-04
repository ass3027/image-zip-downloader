package com.example.image_zip_downloader

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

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
 * same direction (drag the page to the right to reveal the next one).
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

                Text(
                    "${pagerState.currentPage + 1} / ${state.images.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag(ImageViewerTags.PAGE_INDICATOR)
                )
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

/** Test tags for [ImageViewerScreen] UI tests. */
object ImageViewerTags {
    const val PAGER = "image_viewer_pager"
    const val PAGE_INDICATOR = "image_viewer_page_indicator"
    const val LOADING = "image_viewer_loading"
}
