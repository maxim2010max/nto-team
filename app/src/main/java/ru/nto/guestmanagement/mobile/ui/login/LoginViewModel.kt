package ru.nto.guestmanagement.mobile.ui.login
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.R
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.SessionStorage
private val codePattern = Regex("^[A-Za-z0-9]{4}$")
data class  LoginUiState(
    val code: String = "",
    val loading: Boolean = false,
    val errorMessageRes: Int? = null,
    val checkingSaved: Boolean = true,
    val loggedIn: Boolean = false,
) {
    val codeIsValid: Boolean get() = codePattern.matches(code)
    val canSubmit: Boolean get() = codeIsValid && !loading && !checkingSaved
}
class LoginViewModel(
    private val session: SessionStorage,
    private val api: RequestsApi,
    private val sessionExpired: Boolean,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (sessionExpired) {
                session.clear()
                _state.update { it.copy(checkingSaved = false) }
            } else {
                val savedCode = session.current()
                if (!savedCode.isNullOrBlank()) {
                    _state.update { it.copy(checkingSaved = false, loggedIn = true) }
                } else {
                    _state.update { it.copy(checkingSaved = false) }
                }
            }
        }
    }
    fun onCodeChange(value: String) {
        _state.update { it.copy(code = value, errorMessageRes = null) }
    }

    fun submit() {
        val current = _state.value
        if (!current.canSubmit) return

        _state.update { it.copy(loading = true, errorMessageRes = null) }

        viewModelScope.launch {
            when (api.auth(current.code)) {
                is ApiResult.Success -> {
                    session.save(current.code)
                    _state.update { it.copy(loading = false, loggedIn = true) }
                }
                ApiResult.Unauthorized -> finishWithError(R.string.login_error_unknown_code)
                ApiResult.Network -> finishWithError(R.string.login_error_network)
                else -> finishWithError(R.string.login_error_other)
            }
        }
    }

    private fun finishWithError(messageRes: Int) {
        _state.update { it.copy(loading = false, errorMessageRes = messageRes) }
    }

}

