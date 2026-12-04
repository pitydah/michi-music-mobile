package androidx.media3.datasource
import android.content.Context
interface DataSource { fun interface Factory { fun createDataSource(): DataSource } }
class ContentDataSource(val context: Context) : DataSource
class FileDataSource : DataSource
