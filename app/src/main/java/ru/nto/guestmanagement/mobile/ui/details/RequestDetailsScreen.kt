package ru.nto.guestmanagement.mobile.ui.details
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.R
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.RequestDetails
import ru.nto.guestmanagement.mobile.data.RequestStatus
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.formatDateTime
import ru.nto.guestmanagement.mobile.di.AppContainer
import ru.nto.guestmanagement.mobile.ui.TestIds
import ru.nto.guestmanagement.mobile.ui.common.StatusLabel
import ru.nto.guestmanagement.mobile.ui.common.containerViewModel
import ru.nto.guestmanagement.mobile.ui.refresh.RefreshGate
import ru.nto.guestmanagement.mobile.ui.refresh.ResumeEffect

private data class DetailsUiState(
    val details: RequestDetails? = null,
    val loading: Boolean = false,
    val initialError: String? = null,
    val offline: Boolean = false,
    val showConfirm: Boolean = false,
    val canceling: Boolean = false,
    val cancelError: String? = null,
)

private class DetailsViewModel(
    private val container: AppContainer,
    private val requestId: Long,
) : ViewModel() {

    private val api = RequestsApi(container.httpClient)
    private val refreshGate = RefreshGate()

    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    fun refresh(onSessionExpired: () -> Unit) {
        refreshGate.launch(viewModelScope) {
            fetchDetails(onSessionExpired)
        }
    }

    fun openConfirm() {
        _state.update { it.copy(showConfirm = true) }
    }

    fun closeConfirm() {
        _state.update { it.copy(showConfirm = false) }
    }

    fun confirmCancel(onSessionExpired: () -> Unit) {
        if (_state.value.canceling) return

        _state.update { it.copy(showConfirm = false, canceling = true) }

        viewModelScope.launch {
            val code = container.session.current()
            if (code == null) {
                _state.update { it.copy(canceling = false) }
                onSessionExpired()
                return@launch
            }

            when (val result = api.cancel(code, requestId)) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            details = result.value,
                            canceling = false,
                            cancelError = null,
                            offline = false,
                        )
                    }
                }

                ApiResult.Unauthorized -> {
                    container.session.clear()
                    _state.update { it.copy(canceling = false) }
                    onSessionExpired()
                }

                is ApiResult.Conflict -> {
                    _state.update {
                        it.copy(
                            canceling = false,
                            cancelError = "Заявка уже рассмотрена",
                        )
                    }
                    refreshGate.cancel()
                    refreshGate.launch(viewModelScope) {
                        fetchDetails(onSessionExpired)
                    }
                }

                ApiResult.NotFound -> {
                    _state.update {
                        it.copy(
                            canceling = false,
                            cancelError = "Заявка не найдена",
                        )
                    }
                }

                is ApiResult.Failure -> {
                    _state.update {
                        it.copy(
                            canceling = false,
                            cancelError = result.message?.takeIf { message -> message.isNotBlank() }
                                ?: "Не удалось отменить заявку",
                        )
                    }
                }

                ApiResult.Network -> {
                    _state.update {
                        it.copy(
                            canceling = false,
                            cancelError = "Нет связи с сервером",
                        )
                    }
                }

                is ApiResult.FieldErrors -> {
                    _state.update {
                        it.copy(
                            canceling = false,
                            cancelError = "Ошибка при отмене заявки",
                        )
                    }
                }
            }
        }
    }

    private suspend fun fetchDetails(onSessionExpired: () -> Unit) {
        val hasData = _state.value.details != null
        _state.update {
            it.copy(
                loading = true,
                initialError = if (hasData) null else it.initialError,
            )
        }

        val code = container.session.current()
        if (code == null) {
            _state.update { it.copy(loading = false) }
            onSessionExpired()
            return
        }

        when (val result = api.get(code, requestId)) {
            is ApiResult.Success -> {
                _state.update {
                    it.copy(
                        details = result.value,
                        loading = false,
                        initialError = null,
                        offline = false,
                    )
                }
            }

            ApiResult.Unauthorized -> {
                container.session.clear()
                _state.update { it.copy(loading = false) }
                onSessionExpired()
            }

            ApiResult.NotFound -> applyLoadError(hasData, "Заявка не найдена")

            is ApiResult.Failure -> {
                val message = result.message?.takeIf { it.isNotBlank() } ?: "Ошибка загрузки"
                applyLoadError(hasData, message)
            }

            ApiResult.Network -> applyLoadError(hasData, "Нет связи с сервером")

            is ApiResult.Conflict,
            is ApiResult.FieldErrors -> applyLoadError(hasData, "Не удалось загрузить заявку")
        }
    }

    private fun applyLoadError(hasData: Boolean, message: String) {
        _state.update {
            if (hasData) {
                it.copy(loading = false, offline = true)
            } else {
                it.copy(loading = false, initialError = message, offline = false)
            }
        }
    }
}

@Composable
fun RequestDetailsScreen(
    container: AppContainer,
    requestId: Long,
    onBack: () -> Unit,
    onSessionExpired: () -> Unit,
) {
    val viewModel = containerViewModel { DetailsViewModel(container, requestId) }
    val state by viewModel.state.collectAsState()
    val details = state.details
    val initialError = state.initialError

    ResumeEffect {
        viewModel.refresh(onSessionExpired)
    }

    if (state.showConfirm) {
        CancelConfirmDialog(
            onConfirm = { viewModel.confirmCancel(onSessionExpired) },
            onDismiss = viewModel::closeConfirm,
        )
    }

    Scaffold(
        topBar = {
            DetailsTopBar(
                onBack = onBack,
                onRefresh = { viewModel.refresh(onSessionExpired) },
            )
        },
        bottomBar = {
            DetailsBottomBar(
                details = details,
                cancelError = state.cancelError,
                canceling = state.canceling,
                onCancel = viewModel::openConfirm,
            )
        },
    ) { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            when {
                details == null && initialError != null -> {
                    DetailsError(
                        message = initialError,
                        onRetry = { viewModel.refresh(onSessionExpired) },
                    )
                }

                details == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                else -> {
                    DetailsContent(
                        details = details,
                        offline = state.offline,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsTopBar(
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.details_title)) },
        navigationIcon = {
            TextButton(
                onClick = onBack,
                modifier = Modifier.testTag(TestIds.DETAILS_BACK),
            ) {
                Text(stringResource(R.string.action_back))
            }
        },
        actions = {
            TextButton(
                onClick = onRefresh,
                modifier = Modifier.testTag(TestIds.DETAILS_REFRESH),
            ) {
                Text(stringResource(R.string.action_refresh))
            }
        },
    )
}

@Composable
private fun DetailsBottomBar(
    details: RequestDetails?,
    cancelError: String?,
    canceling: Boolean,
    onCancel: () -> Unit,
) {
    if (details == null) return
    if (details.status != RequestStatus.PENDING && cancelError == null) return

    Surface(
        modifier = Modifier.navigationBarsPadding(),
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (cancelError != null) {
                Text(
                    text = cancelError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(TestIds.DETAILS_CANCEL_ERROR),
                )
            }

            if (details.status == RequestStatus.PENDING) {
                Button(
                    onClick = onCancel,
                    enabled = !canceling,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag(TestIds.DETAILS_CANCEL),
                ) {
                    Text(stringResource(R.string.details_cancel))
                }
            }
        }
    }
}

@Composable
private fun DetailsContent(
    details: RequestDetails,
    offline: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        if (offline) {
            OfflineBanner()
            Spacer(modifier = Modifier.height(8.dp))
        }
        DetailsCard(details)
    }
}

@Composable
private fun CancelConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.details_cancel_title)) },
        text = { Text(stringResource(R.string.details_cancel_text)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(TestIds.DETAILS_CANCEL_CONFIRM),
            ) {
                Text(stringResource(R.string.details_cancel))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(TestIds.DETAILS_CANCEL_DISMISS),
            ) {
                Text(stringResource(R.string.action_back))
            }
        },
    )
}

@Composable
private fun DetailsError(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TestIds.DETAILS_ERROR),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onRetry,
            modifier = Modifier.testTag(TestIds.DETAILS_RETRY),
        ) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

@Composable
private fun OfflineBanner() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.offline),
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag(TestIds.DETAILS_OFFLINE),
        )
    }
}

@Composable
private fun DetailsCard(details: RequestDetails) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            StatusRow(details.status)

            Spacer(modifier = Modifier.height(8.dp))

            InfoRow(
                label = stringResource(R.string.details_label_id),
                value = details.id.toString(),
                tag = TestIds.DETAILS_ID,
            )
            InfoRow(
                label = stringResource(R.string.details_label_name),
                value = details.fullName,
                tag = TestIds.DETAILS_NAME,
            )
            InfoRow(
                label = stringResource(R.string.details_label_phone),
                value = details.phone,
                tag = TestIds.DETAILS_PHONE,
            )

            details.organization?.takeIf { it.isNotBlank() }?.let { organization ->
                InfoRow(
                    label = stringResource(R.string.details_label_organization),
                    value = organization,
                    tag = TestIds.DETAILS_ORGANIZATION,
                )
            }

            InfoRow(
                label = stringResource(R.string.details_label_purpose),
                value = details.purpose,
                tag = TestIds.DETAILS_PURPOSE,
            )
            InfoRow(
                label = stringResource(R.string.details_label_from),
                value = formatDateTime(details.validFrom),
                tag = TestIds.DETAILS_VALID_FROM,
            )
            InfoRow(
                label = stringResource(R.string.details_label_to),
                value = formatDateTime(details.validTo),
                tag = TestIds.DETAILS_VALID_TO,
            )
            InfoRow(
                label = stringResource(R.string.details_label_created),
                value = formatDateTime(details.createdAt),
                tag = TestIds.DETAILS_CREATED_AT,
            )
            InfoRow(
                label = stringResource(R.string.details_label_updated),
                value = formatDateTime(details.updatedAt),
                tag = TestIds.DETAILS_UPDATED_AT,
            )

            if (details.status == RequestStatus.REJECTED) {
                details.comment?.let { comment ->
                    Spacer(modifier = Modifier.height(8.dp))
                    CommentBlock(comment)
                }
            }
        }
    }
}

@Composable
private fun StatusRow(status: RequestStatus) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.details_label_status),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.weight(1f))
        StatusLabel(
            status = status,
            tag = TestIds.DETAILS_STATUS,
        )
    }
}

@Composable
private fun CommentBlock(comment: String) {
    Text(
        text = stringResource(R.string.details_label_comment),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        text = comment,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(TestIds.DETAILS_COMMENT),
    )
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(112.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .testTag(tag),
        )
    }
}
