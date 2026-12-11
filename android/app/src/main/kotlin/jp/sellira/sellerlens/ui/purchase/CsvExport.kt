package jp.sellira.sellerlens.ui.purchase

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.time.ZoneId
import jp.sellira.sellerlens.models.PurchaseListCsv
import jp.sellira.sellerlens.models.PurchaseListItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 仕入れリストの CSV をキャッシュへ書き出し、他のアプリへ共有する。中身・パス・例外の文言はログに出さない。 */
object CsvExport {
    const val AUTHORITY_SUFFIX = ".fileprovider"
    private const val DIR_NAME = "exports"

    /** cacheDir/exports/ の中の古いファイルを消してから、BOM つき UTF-8 で書く。失敗は null(例外を投げない)。 */
    suspend fun write(
        cacheDir: File,
        items: List<PurchaseListItem>,
        nowMs: Long,
        zone: ZoneId,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): File? = withContext(io) {
        try {
            val dir = File(cacheDir, DIR_NAME)
            if (dir.exists() && !dir.isDirectory) return@withContext null
            if (!dir.exists() && !dir.mkdirs()) return@withContext null
            dir.listFiles()?.forEach { if (it.isFile) it.delete() }
            val file = File(dir, PurchaseListCsv.fileName(nowMs))
            file.writeBytes((PurchaseListCsv.BOM + PurchaseListCsv.makeCsv(items, zone)).toByteArray(Charsets.UTF_8))
            file
        } catch (_: Exception) {
            null
        }
    }

    /** ACTION_SEND(text/csv)。FileProvider の URI を EXTRA_STREAM と ClipData に入れ、読み取りの許可を付けた chooser を返す。 */
    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
