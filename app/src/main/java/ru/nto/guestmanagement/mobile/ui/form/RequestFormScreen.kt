package ru.nto.guestmanagement.mobile.ui.form
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.R
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.CreateRequestBody
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.toApi
import ru.nto.guestmanagement.mobile.di.AppContainer
import ru.nto.guestmanagement.mobile.ui.TestIds
import ru.nto.guestmanagement.mobile.ui.common.containerViewModel

private data class FormErrors(
    val fullName: String? = null,
    val phone: String? = null,
    val organization: String? = null,
    val purpose: String? = null,
    val date: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
)

private data class FormUiState(
    val fullName: String = "",
    val phone: String = "",
    val organization: String = "",
    val purpose: String = "",
    val date: String = "",
    val timeFrom: String = "",
    val timeTo: String = "",
    val triedSubmit: Boolean = false,
    val clientErrors: FormErrors = FormErrors(),
    val serverErrors: FormErrors = FormErrors(),
    val commonError: String? = null,
    val loading: Boolean = false,
) {
    val fullNameError: String? get() = serverErrors.fullName ?: clientErrors.fullName
    val phoneError: String? get() = serverErrors.phone ?: clientErrors.phone
    val organizationError: String? get() = serverErrors.organization ?: clientErrors.organization
    val purposeError: String? get() = serverErrors.purpose ?: clientErrors.purpose
    val dateError: String? get() = serverErrors.date ?: clientErrors.date
    val validFromError: String? get() = serverErrors.validFrom ?: clientErrors.validFrom
    val validToError: String? get() = serverErrors.validTo ?: clientErrors.validTo

    val hasErrors: Boolean
        get() = fullNameError != null ||
            phoneError != null ||
            organizationError != null ||
            purposeError != null ||
            dateError != null ||
            validFromError != null ||
            validToError != null
}

private class FormViewModel(private val container: AppContainer,
    ) : ViewModel() {

    private val api = RequestsApi(container.httpClient)

    private val _state = MutableStateFlow(FormUiState())
    val state: StateFlow<FormUiState> = _state.asStateFlow()

    private val dateFormatter = DateTimeFormatter
        .ofPattern("dd.MM.uuuu", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    private val timeFormatter = DateTimeFormatter
        .ofPattern("HH:mm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    fun changeFullName(value: String) = updateState {
        it.copy(fullName = value, serverErrors = it.serverErrors.copy(fullName = null))
    }

    fun changePhone(value: String) = updateState {
        it.copy(phone = value, serverErrors = it.serverErrors.copy(phone = null))
    }

    fun changeOrganization(value: String) = updateState {
        it.copy(organization = value, serverErrors = it.serverErrors.copy(organization = null))
    }

    fun changePurpose(value: String) = updateState {
        it.copy(purpose = value, serverErrors = it.serverErrors.copy(purpose = null))
    }

    fun changeDate(value: String) = updateState {
        it.copy(date = value)
    }

    fun changeValidFrom(value: String) = updateState {
        it.copy(timeFrom = value, serverErrors = it.serverErrors.copy(validFrom = null))
    }

    fun changeValidTo(value: String) = updateState {
        it.copy(timeTo = value, serverErrors = it.serverErrors.copy(validTo = null))
    }

    private fun updateState(transform: (FormUiState) -> FormUiState) {
        _state.update { current ->
            val next = transform(current).copy(commonError = null)
            if (next.triedSubmit) {
                validate(next)
            } else {
                next
            }
        }
    }

    fun send(onCreated: () -> Unit, onSessionExpired: () -> Unit) {
        val current = _state.value
        if (current.loading) {
            return
        }

        val checked = validate(
            current.copy(
                triedSubmit = true,
                serverErrors = FormErrors(),
                commonError = null,
            )
        )
        val body = makeBody(checked)
        if (body == null) {
            _state.value = checked
            return
        }

        _state.value = checked.copy(loading = true)

        viewModelScope.launch {
            val code = container.session.current()
            if (code == null) {
                _state.update { it.copy(loading = false) }
                onSessionExpired()
                return@launch
            }

            when (val result = api.create(code, body)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(loading = false) }
                    onCreated()
                }

                ApiResult.Unauthorized -> {
                    container.session.clear()
                    _state.update { it.copy(loading = false) }
                    onSessionExpired()
                }

                is ApiResult.FieldErrors -> {
                    val errors = result.errors
                    _state.update {
                        it.copy(
                            loading = false,
                            commonError = null,
                            serverErrors = FormErrors(
                                fullName = errors["fullName"],
                                phone = errors["phone"],
                                organization = errors["organization"],
                                purpose = errors["purpose"],
                                validFrom = errors["validFrom"],
                                validTo = errors["validTo"],
                            ),
                        )
                    }
                }

                is ApiResult.Conflict -> {
                    val message = if (result.message == "Duplicate request" || result.message.isNullOrBlank()) {
                        "На это время уже есть заявка для указанного телефона"
                    } else {
                        result.message.orEmpty()
                    }
                    _state.update { it.copy(loading = false, commonError = message) }
                }

                is ApiResult.Failure -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            commonError = result.message?.takeIf { message -> message.isNotBlank() }
                                ?: "Ошибка сервера",
                        )
                    }
                }

                ApiResult.Network -> {
                    _state.update { it.copy(loading = false, commonError = "Нет связи с сервером") }
                }

                ApiResult.NotFound -> {
                    _state.update { it.copy(loading = false, commonError = "Ошибка запроса") }
                }
            }
        }
    }

    private fun validate(state: FormUiState): FormUiState {
        val fullName = state.fullName.trim()
        val fullNameError = when {
            fullName.isEmpty() -> "Заполните ФИО"
            fullName.length !in 5..150 -> "От 5 до 150 символов"
            else -> null
        }

        val phone = state.phone.trim()
        val phoneError = when {
            phone.isEmpty() -> "Заполните телефон"
            !isValidPhone(phone) -> "Нужен формат +7 и 10 цифр"
            else -> null
        }

        val organization = state.organization.trim()
        val organizationError = if (organization.length > 150) {
            "Не больше 150 символов"
        } else {
            null
        }

        val purpose = state.purpose.trim()
        val purposeError = when {
            purpose.isEmpty() -> "Укажите цель"
            purpose.length !in 5..200 -> "От 5 до 200 символов"
            else -> null
        }

        val date = parseDate(state.date.trim())
        val dateError = if (date == null) "Неверная дата (ДД.ММ.ГГГГ)" else null

        val timeFrom = parseTime(state.timeFrom.trim())
        var validFromError: String? = if (timeFrom == null) "Неверное время (ЧЧ:ММ)" else null

        val timeTo = parseTime(state.timeTo.trim())
        var validToError: String? = if (timeTo == null) "Неверное время (ЧЧ:ММ)" else null

        val now = container.timeProvider.now()
        if (date != null && timeFrom != null && LocalDateTime.of(date, timeFrom).isBefore(now)) {
            validFromError = "Начало не может быть в прошлом"
        }
        if (timeFrom != null && timeTo != null && !timeTo.isAfter(timeFrom)) {
            validToError = "Окончание должно быть позже начала"
        }

        return state.copy(
            clientErrors = FormErrors(
                fullName = fullNameError,
                phone = phoneError,
                organization = organizationError,
                purpose = purposeError,
                date = dateError,
                validFrom = validFromError,
                validTo = validToError,
            ),
        )
    }

    private fun makeBody(state: FormUiState): CreateRequestBody? {
        if (state.hasErrors) {
            return null
        }

        val date = parseDate(state.date.trim()) ?: return null
        val timeFrom = parseTime(state.timeFrom.trim()) ?: return null
        val timeTo = parseTime(state.timeTo.trim()) ?: return null

        return CreateRequestBody(
            fullName = state.fullName.trim(),
            phone = state.phone.trim(),
            organization = state.organization.trim().takeIf { it.isNotEmpty() },
            purpose = state.purpose.trim(),
            validFrom = LocalDateTime.of(date, timeFrom).toApi(),
            validTo = LocalDateTime.of(date, timeTo).toApi(),
        )
    }

    private fun isValidPhone(phone: String): Boolean =
        phone.length == 12 &&
            phone.startsWith("+7") &&
            phone.drop(2).all { it in '0'..'9' }

    private fun parseDate(value: String): LocalDate? =
        try {
            LocalDate.parse(value, dateFormatter)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun parseTime(value: String): LocalTime? =
        try {
            LocalTime.parse(value, timeFormatter)
        } catch (_: DateTimeParseException) {
            null
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestFormScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onCreated: () -> Unit,
    onSessionExpired: () -> Unit,
) {
    val viewModel = containerViewModel { FormViewModel(container) }
    val state by viewModel.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.form_title)) },
                navigationIcon = {
                    TextButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(TestIds.FORM_BACK),
                    ) {
                        Text(stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FormField(
                value = state.fullName,
                onValueChange = viewModel::changeFullName,
                label = stringResource(R.string.form_full_name),
                tag = TestIds.FORM_FULL_NAME,
                error = state.fullNameError,
                errorTag = TestIds.FORM_ERROR_FULL_NAME,
            )
            FormField(
                value = state.phone,
                onValueChange = viewModel::changePhone,
                label = stringResource(R.string.form_phone),
                tag = TestIds.FORM_PHONE,
                error = state.phoneError,
                errorTag = TestIds.FORM_ERROR_PHONE,
                keyboardType = KeyboardType.Phone,
            )
            FormField(
                value = state.organization,
                onValueChange = viewModel::changeOrganization,
                label = stringResource(R.string.form_organization),
                tag = TestIds.FORM_ORGANIZATION,
                error = state.organizationError,
                errorTag = TestIds.FORM_ERROR_ORGANIZATION,
            )
            FormField(
                value = state.purpose,
                onValueChange = viewModel::changePurpose,
                label = stringResource(R.string.form_purpose),
                tag = TestIds.FORM_PURPOSE,
                error = state.purposeError,
                errorTag = TestIds.FORM_ERROR_PURPOSE,
            )
            FormField(
                value = state.date,
                onValueChange = viewModel::changeDate,
                label = stringResource(R.string.form_date),
                tag = TestIds.FORM_DATE,
                error = state.dateError,
                errorTag = TestIds.FORM_ERROR_DATE,
            )
            FormField(
                value = state.timeFrom,
                onValueChange = viewModel::changeValidFrom,
                label = stringResource(R.string.form_time_from),
                tag = TestIds.FORM_TIME_FROM,
                error = state.validFromError,
                errorTag = TestIds.FORM_ERROR_VALID_FROM,
            )
            FormField(
                value = state.timeTo,
                onValueChange = viewModel::changeValidTo,
                label = stringResource(R.string.form_time_to),
                tag = TestIds.FORM_TIME_TO,
                error = state.validToError,
                errorTag = TestIds.FORM_ERROR_VALID_TO,
            )

            state.commonError?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(TestIds.FORM_ERROR_COMMON),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.testTag(TestIds.FORM_LOADING),
                    )
                }
            }

            Button(
                onClick = { viewModel.send(onCreated, onSessionExpired) },
                enabled = !state.loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag(TestIds.FORM_SUBMIT),
            ) {
                Text(stringResource(R.string.form_submit))
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    tag: String,
    error: String?,
    errorTag: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    )

    if (error != null) {
        Text(
            text = error,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp)
                .testTag(errorTag),
        )
    }
}
