package app.learnbrowser.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.learnbrowser.PicturesModel
import app.learnbrowser.R
import app.learnbrowser.web.PagePicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The menu of a held picture, the picture itself and what there is to say about them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PictureOverlay(pictures: PicturesModel) {
    val context = LocalContext.current
    LaunchedEffect(pictures.notice) {
        val text = when (pictures.notice ?: return@LaunchedEffect) {
            PicturesModel.Notice.FAILED -> R.string.picture_failed
            PicturesModel.Notice.COPIED -> R.string.picture_copied
        }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        pictures.notice = null
    }
    pictures.held?.let {
        ModalBottomSheet({ pictures.held = null }, Modifier.statusBarsPadding()) {
            PictureMenu(it, pictures::download, pictures::show, pictures::copy, pictures::share)
        }
    }
    if (pictures.isLoading) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    pictures.shown?.let { PictureViewer(pictures.album, it, pictures::see, pictures::close) }
}

@Composable
internal fun PictureMenu(picture: PagePicture, onDownload: () -> Unit, onShow: () -> Unit, onCopy: () -> Unit, onShare: () -> Unit) = Column(Modifier.navigationBarsPadding()) {
    Text(
        if (picture.isInside) stringResource(R.string.picture_inside) else picture.url.substringAfter("://"),
        Modifier.padding(horizontal = 24.dp).padding(bottom = 14.dp), MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
    )
    HorizontalDivider()
    for ((text, action) in listOf(
        R.string.picture_download to onDownload, R.string.picture_show to onShow, R.string.picture_copy to onCopy, R.string.picture_share to onShare,
    )) Text(
        stringResource(text), Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action).padding(horizontal = 24.dp, vertical = 18.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}

/** The picture on the whole screen. Two fingers make it bigger, and so does a double tap; a swipe to the side leads to the next one of the [album]. */
@Composable
private fun PictureViewer(album: List<Uri>, first: Uri, onSee: (Uri) -> Unit, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val pager = rememberPagerState(album.indexOf(first).coerceAtLeast(0)) { album.size }
    LaunchedEffect(pager.settledPage) { album.getOrNull(pager.settledPage)?.let(onSee) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // The neighbours are read beforehand, so that they are there when the finger moves.
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, pageSpacing = 16.dp, key = { album[it].toString() }) {
            PicturePage(album[it], isCurrent = pager.settledPage == it)
        }
        val dark = Color.Black.copy(alpha = 0.4f)
        IconButton(onClose, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp).background(dark, CircleShape)) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close_panel), tint = Color.White)
        }
        if (album.size > 1) Text(
            "${pager.currentPage + 1} / ${album.size}",
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp).background(dark, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
            Color.White, style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun PicturePage(file: Uri, isCurrent: Boolean) {
    val context = LocalContext.current
    val picture by produceState<Result<Bitmap>?>(null, file) { value = withContext(Dispatchers.IO) { read(context.contentResolver, file) } }
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(isCurrent) {
        if (isCurrent) return@LaunchedEffect
        scale = 1f
        shift = Offset.Zero
    }
    Box(
        Modifier.fillMaxSize().clipToBounds().pointerInput(file) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    // One finger on a picture of the usual size turns the page.
                    val isOurs = scale > 1f || event.changes.count { it.pressed } > 1
                    if (!isOurs || event.changes.any { it.isConsumed }) continue
                    scale = (scale * event.calculateZoom()).coerceIn(1f, 8f)
                    val far = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                    shift = (shift + event.calculatePan()).let { Offset(it.x.coerceIn(-far.x, far.x), it.y.coerceIn(-far.y, far.y)) }
                    // A tap that trembles a little stays a tap.
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }.pointerInput(file) {
            detectTapGestures(onDoubleTap = {
                scale = if (scale > 1f) 1f else 2.5f
                shift = Offset.Zero
            })
        },
        Alignment.Center,
    ) {
        val result = picture
        when {
            result == null -> CircularProgressIndicator()
            result.isFailure -> Text(stringResource(R.string.picture_unknown), Modifier.padding(32.dp), Color.White)
            else -> Image(
                result.getOrThrow().asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private const val MAX_SIDE = 4096

private fun read(resolver: ContentResolver, file: Uri): Result<Bitmap> = runCatching {
    if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, file)) { decoder, info, _ ->
        decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / MAX_SIDE + 1).coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(file)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        resolver.openInputStream(file)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = maxOf(bounds.outWidth, bounds.outHeight) / MAX_SIDE + 1 })!!
        }
    }
}
