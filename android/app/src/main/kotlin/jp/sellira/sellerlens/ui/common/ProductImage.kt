package jp.sellira.sellerlens.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import jp.sellira.sellerlens.R

/**
 * 商品画像(既定は 80dp 四方・角丸8)。読み込み中はスピナー、失敗・URL なしは画像アイコン。
 * 画像の読み込みは Coil(メモリ・ディスクキャッシュつき)。外すときはこのファイルだけ書き換えればよい。
 */
@Composable
fun ProductImage(url: String?, modifier: Modifier = Modifier, placeholderPadding: Dp = 20.dp) {
    val boxModifier = modifier
        .size(80.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    if (url.isNullOrBlank()) {
        ImagePlaceholder(boxModifier, placeholderPadding)
        return
    }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = stringResource(R.string.result_image_description),
        contentScale = ContentScale.Fit,
        modifier = boxModifier,
        loading = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        },
        error = { ImagePlaceholder(Modifier.fillMaxSize(), placeholderPadding) },
        success = { SubcomposeAsyncImageContent() },
    )
}

@Composable
private fun ImagePlaceholder(modifier: Modifier, padding: Dp) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Outlined.Image,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(padding).fillMaxSize(),
        )
    }
}
