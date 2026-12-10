package ru.nto.guestmanagement.mobile.ui.list
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import ru.nto.guestmanagement.mobile.data.RequestStatus
import ru.nto.guestmanagement.mobile.data.RequestSummary
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.formatDate
import ru.nto.guestmanagement.mobile.data.formatInterval
import ru.nto.guestmanagement.mobile.di.AppContainer
import ru.nto.guestmanagement.mobile.ui.TestIds
import ru.nto.guestmanagement.mobile.ui.common.StatusLabel
import ru.nto.guestmanagement.mobile.ui.common.containerViewModel
import ru.nto.guestmanagement.mobile.ui.refresh.RefreshGate
import ru.nto.guestmanagement.mobile.ui.refresh.ResumeEffect

private enum class RequestFilter(
    val label: String,
    val status: RequestStatus?,
    val tag: String,
) {
    ALL("Все", null, TestIds.REQUESTS_FILTER_ALL),
    PENDING("На рассмотрении", RequestStatus.PENDING, TestIds.REQUESTS_FILTER_PENDING),
    APPROVED("Одобрены", RequestStatus.APPROVED, TestIds.REQUESTS_FILTER_APPROVED),
    REJECTED("Отклонены", RequestStatus.REJECTED, TestIds.REQUESTS_FILTER_REJECTED),
    CANCELLED("Отменены", RequestStatus.CANCELLED, TestIds.REQUESTS_FILTER_CANCELLED),
}

private data class ListUiState(
    val filter: RequestFilter = RequestFilter.ALL,
    val items: List<RequestSummary>? = null,
    val loading: Boolean = false,
    val initialError: String? = null,
    val offline: Boolean = false,
)

private class ListViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val api = RequestsApi(container.httpClient)
    private val refreshGate = RefreshGate()

    private val _state = MutableStateFlow(ListUiState())
    val state: StateFlow<ListUiState> = _state.asStateFlow()

    fun refresh(onSessionExpired: () -> Unit) {
        val currentFilter = _state.value.filter
        refreshGate.launch(viewModelScope) {
            load(currentFilter, onSessionExpired)
        }
    }

    fun selectFilter(filter: RequestFilter, onSessionExpired: () -> Unit) {
        if (_state.value.filter == filter && _state.value.items != null) {
            return
        }

        refreshGate.cancel()
        _state.update {
            it.copy(
                filter = filter,
                items = null,
                initialError = null,
                offline = false,
                loading = true,
            )
        }
        refreshGate.launch(viewModelScope) {
            load(filter, onSessionExpired)
        }
    }

    private suspend fun load(filter: RequestFilter, onSessionExpired: () -> Unit) {
        val hasData = _state.value.items != null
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

        when (val result = api.list(code, filter.status)) {
            is ApiResult.Success -> {
                _state.update {
                    it.copy(
                        items = result.value,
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

            is ApiResult.Failure -> {
                val message = result.message?.takeIf { it.isNotBlank() } ?: "Ошибка загрузки списка"
                applyLoadError(hasData, message)
            }

            ApiResult.Network -> applyLoadError(hasData, "Нет связи с сервером")

            ApiResult.NotFound,
            is ApiResult.Conflict,
            is ApiResult.FieldErrors -> applyLoadError(hasData, "Не удалось загрузить заявки")
        }
    }

    private fun applyLoadError(hasData: Boolean, message: String) {
        _state.update {
            if (hasData) {
                it.copy(loading = false, initialError = null, offline = true)
            } else {
                it.copy(loading = false, initialError = message, offline = false)
            }
        }
    }
}

@Composable
fun RequestListScreen(
    container: AppContainer,
    onOpenDetails: (Long) -> Unit,
    onAddRequest: () -> Unit,
    onLogout: () -> Unit,
    onSessionExpired: () -> Unit,
) {
    val viewModel = containerViewModel { ListViewModel(container) }
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    ResumeEffect {
        viewModel.refresh(onSessionExpired)
    }

    Scaffold(
        topBar = {
            ListTopBar(
                onRefresh = { viewModel.refresh(onSessionExpired) },
                onLogout = {
                    scope.launch {
                        container.session.clear()
                        onLogout()
                    }
                },
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(horizontal = 12.dp),
        ) {
            FilterRow(
                selected = state.filter,
                onSelect = { filter -> viewModel.selectFilter(filter, onSessionExpired) },
            )

            Spacer(modifier = Modifier.height(6.dp))

            Button(
                onClick = onAddRequest,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .testTag(TestIds.REQUESTS_ADD),
            ) {
                Text(stringResource(R.string.action_add))
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (state.offline && state.items != null) {
                OfflineBanner()
            }

            ListContent(
                state = state,
                onOpenDetails = onOpenDetails,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListTopBar(
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.list_title)) },
        actions = {
            TextButton(
                onClick = onRefresh,
                modifier = Modifier.testTag(TestIds.REQUESTS_REFRESH),
            ) {
                Text(stringResource(R.string.action_refresh))
            }
            TextButton(
                onClick = onLogout,
                modifier = Modifier.testTag(TestIds.REQUESTS_LOGOUT),
            ) {
                Text(stringResource(R.string.action_logout))
            }
        },
    )
}

@Composable
private fun FilterRow(
    selected: RequestFilter,
    onSelect: (RequestFilter) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        RequestFilter.entries.forEach { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                },
                modifier = Modifier.testTag(filter.tag),
            )
        }
    }
}

@Composable
private fun OfflineBanner() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
    ) {
        Text(
            text = stringResource(R.string.offline),
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag(TestIds.REQUESTS_OFFLINE),
        )
    }
}

@Composable
private fun ListContent(
    state: ListUiState,
    onOpenDetails: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = state.items
    val initialError = state.initialError

    Box(modifier = modifier) {
        when {
            items == null && initialError != null -> {
                CenteredContent {
                    Text(
                        text = initialError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .padding(16.dp)
                            .testTag(TestIds.REQUESTS_ERROR),
                    )
                }
            }

            items == null -> {
                CenteredContent {
                    CircularProgressIndicator()
                }
            }

            items.isEmpty() -> {
                CenteredContent {
                    Text(
                        text = stringResource(R.string.list_empty),
                        modifier = Modifier
                            .padding(16.dp)
                            .testTag(TestIds.REQUESTS_EMPTY),
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(items, key = { _, request -> request.id }) { position, request ->
                        RequestCard(
                            position = position,
                            request = request,
                            onOpen = { onOpenDetails(request.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredContent(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun RequestCard(
    position: Int,
    request: RequestSummary,
    onOpen: () -> Unit,
) {
    val currentOnOpen by rememberUpdatedState(onOpen)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(TestIds.requestsPos(position))
            .semantics {
                role = Role.Button
                onClick(label = "Открыть заявку") {
                    currentOnOpen()
                    true
                }
            }
            .pointerInput(request.id) {
                detectTapGestures { currentOnOpen() }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = request.fullName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestIds.REQUEST_NAME),
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatDate(request.validFrom),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(TestIds.REQUEST_DATE),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatInterval(request.validFrom, request.validTo),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(TestIds.REQUEST_TIME),
                )
                Spacer(modifier = Modifier.weight(1f))
                StatusLabel(
                    status = request.status,
                    tag = TestIds.REQUEST_STATUS,
                )
            }
        }
    }
}
