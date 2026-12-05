package com.vislupus.omnichat.ui.common

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.container
import com.vislupus.omnichat.data.files.AttachmentException
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.domain.ErrorCodes
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.LlmException

/** Text that is resolved in the UI layer (keeps ViewModels free of Context). */
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(@PluralsRes val id: Int, val count: Int, val args: List<Any> = emptyList()) : UiText
    data class Raw(val text: String) : UiText
    /** Localized headline plus the provider's own detail message. */
    data class Error(@StringRes val title: Int, val detail: String) : UiText

    fun resolve(context: Context): String = when (this) {
        is Res -> if (args.isEmpty()) context.getString(id) else context.getString(id, *args.toTypedArray())
        is Plural -> context.resources.getQuantityString(id, count, *(args.ifEmpty { listOf(count) }).toTypedArray())
        is Raw -> text
        is Error -> if (detail.isBlank()) context.getString(title) else context.getString(R.string.error_with_detail, context.getString(title), detail)
    }
}

@Composable
@ReadOnlyComposable
fun UiText.asString(): String = resolve(LocalContext.current)

/** Creates a ViewModel with access to the app container and its SavedStateHandle (nav args). */
@Composable
inline fun <reified VM : ViewModel> omniViewModel(
    key: String? = null,
    crossinline create: (AppContainer, SavedStateHandle) -> VM,
): VM {
    val container = LocalContext.current.container
    return viewModel(
        key = key,
        factory = viewModelFactory {
            initializer { create(container, createSavedStateHandle()) }
        },
    )
}

/** Localized headline for a provider / network failure. */
@StringRes
fun errorTitleRes(kind: String?): Int = when (kind) {
    ErrorKind.AUTH.name -> R.string.error_auth
    ErrorKind.NO_KEY.name -> R.string.error_no_key
    ErrorKind.RATE_LIMIT.name -> R.string.error_rate_limit
    ErrorKind.NOT_FOUND.name -> R.string.error_not_found
    ErrorKind.BAD_REQUEST.name -> R.string.error_bad_request
    ErrorKind.SERVER.name -> R.string.error_server
    ErrorKind.NETWORK.name -> R.string.error_network
    ErrorKind.UNSUPPORTED.name -> R.string.error_unsupported
    ErrorKind.BLOCKED_ENDPOINT.name -> R.string.error_blocked_endpoint
    "interrupted" -> R.string.error_interrupted
    else -> R.string.error_unknown
}

fun Throwable.toUiText(): UiText = when (this) {
    is LlmException -> UiText.Error(errorTitleRes(kind.name), message.orEmpty().take(240))
    is AttachmentException -> UiText.Res(
        when (reason) {
            AttachmentException.Reason.TOO_LARGE -> R.string.attach_too_large
            AttachmentException.Reason.UNSUPPORTED_TYPE -> R.string.attach_unsupported
            AttachmentException.Reason.LOW_STORAGE -> R.string.attach_low_storage
            AttachmentException.Reason.UNREADABLE -> R.string.attach_unreadable
        },
    )
    else -> UiText.Error(R.string.error_unknown, message.orEmpty().take(240))
}

/** Decodes a stored message error into headline + detail. */
fun decodeMessageError(raw: String?): Pair<Int, String>? {
    val d = ErrorCodes.decode(raw) ?: return null
    if (d.kind == ErrorCodes.NOTE) return null
    return errorTitleRes(d.kind) to d.detail
}

fun isTruncationNote(raw: String?): Boolean = ErrorCodes.decode(raw)?.kind == ErrorCodes.NOTE

fun ProviderInfo.usable(): Boolean = hasKey || isCustom
