package io.github.nekomizus.mytube.ui

import android.content.Context
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.ApiError
import io.github.nekomizus.mytube.data.Instance
import org.json.JSONException
import java.io.InterruptedIOException
import javax.net.ssl.SSLException

fun Context.message(error: Throwable, probing: Boolean = false): String = when (error) {
    is Instance.Invalid -> getString(when (error.problem) {
        Instance.Problem.ADDRESS -> R.string.error_address
        Instance.Problem.PORT -> R.string.error_port
        Instance.Problem.CONFLICT -> R.string.error_conflict
    })
    is SSLException -> getString(R.string.error_tls)
    is InterruptedIOException -> getString(R.string.error_timeout)
    is ApiError -> when {
        error.status in 300..399 -> getString(R.string.error_redirect)
        probing && error.status in setOf(0, 401, 403, 404) -> getString(R.string.error_instance)
        error.status == 0 -> getString(R.string.error_invalid)
        error.status == 401 -> getString(R.string.error_expired)
        error.status == 403 -> getString(R.string.error_denied)
        error.status == 404 -> getString(R.string.error_missing)
        error.status == 429 -> (error.retrySeconds ?: 60L).let { resources.getQuantityString(R.plurals.error_limited, it.toInt(), it) }
        !error.detail.isNullOrBlank() -> error.detail
        else -> getString(R.string.error_status, error.status)
    }
    is JSONException, is IllegalArgumentException -> getString(
        if (probing) R.string.error_instance else R.string.error_invalid
    )
    else -> getString(R.string.error_connect)
}
