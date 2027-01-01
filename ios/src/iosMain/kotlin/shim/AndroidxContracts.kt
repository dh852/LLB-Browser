package androidx.activity.result.contract

import android.net.Uri
import app.learnbrowser.pickFiles

object ActivityResultContracts {
    interface Contract<I, O> { fun start(input: I, onResult: (O) -> Unit) }

    class OpenDocument : Contract<Array<String>, Uri?> {
        override fun start(input: Array<String>, onResult: (Uri?) -> Unit) = pickFiles(false) { onResult(it.firstOrNull()) }
    }

    class OpenMultipleDocuments : Contract<Array<String>, List<Uri>> {
        override fun start(input: Array<String>, onResult: (List<Uri>) -> Unit) = pickFiles(true, onResult)
    }

    /** The system asks by itself when the time comes. */
    class RequestPermission : Contract<String, Boolean> {
        override fun start(input: String, onResult: (Boolean) -> Unit) = onResult(true)
    }
}
