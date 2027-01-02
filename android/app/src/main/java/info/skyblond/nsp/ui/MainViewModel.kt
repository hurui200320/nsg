package info.skyblond.nsp.ui

import android.annotation.SuppressLint
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import info.skyblond.nsp.data.DiscoveredCamera
import info.skyblond.nsp.data.PairedCamera
import info.skyblond.nsp.service.CameraConnectionService
import info.skyblond.nsp.service.GpsState
import info.skyblond.nsp.service.ConnectionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

@SuppressLint("StaticFieldLeak")
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private var service: CameraConnectionService? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var startedService = false
    private var isServiceBindingRequested = false
    private val serviceJobs = mutableListOf<Job>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? CameraConnectionService.LocalBinder ?: return
            service = localBinder.service
            _uiState.update { it.copy(serviceBound = true) }
            collectServiceData()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            _uiState.update { it.copy(serviceBound = false) }
            serviceJobs.forEach { it.cancel() }
            serviceJobs.clear()
        }
    }

    fun startAndBindService() {
        val context = getApplication<Application>()
        if (!startedService) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, CameraConnectionService::class.java)
            )
            startedService = true
        }
        if (isServiceBindingRequested) {
            return
        }
        val bound = context.bindService(
            Intent(context, CameraConnectionService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
        isServiceBindingRequested = bound
    }

    fun unbindService() {
        val context = getApplication<Application>()
        try {
            if (isServiceBindingRequested) {
                isServiceBindingRequested = false
                context.unbindService(serviceConnection)
            }
        } catch (_: IllegalArgumentException) {
            // already unbound
        } finally {
            serviceJobs.forEach { it.cancel() }
            serviceJobs.clear()
            service = null
            _uiState.update { it.copy(serviceBound = false) }
        }
    }

    override fun onCleared() {
        unbindService()
        super.onCleared()
    }

    private fun collectServiceData() {
        val svc = service ?: return
        serviceJobs.forEach { it.cancel() }
        serviceJobs.clear()

        svc.state
            .onEach { state -> _uiState.update { it.copy(connectionState = state) } }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }

        svc.discoveredCameras
            .onEach { list -> _uiState.update { it.copy(discoveredCameras = list) } }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }

        svc.savedCameras
            .onEach { list -> _uiState.update { it.copy(savedCameras = list) } }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }

        svc.defaultCameraName
            .onEach { name -> _uiState.update { it.copy(defaultCameraName = name) } }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }

        svc.gpsState
            .onEach { gps -> _uiState.update { it.copy(gpsState = gps) } }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }
        svc.events
            .onEach { message ->
                _uiState.update { state ->
                    val events = (listOf(message) + state.lastEvents).take(100)
                    state.copy(lastEvents = events)
                }
            }
            .launchIn(viewModelScope)
            .also { serviceJobs.add(it) }
    }

    fun onPairClicked() {
        ensureServiceStarted()
        service?.startPairingScan()
        _uiState.update { it.copy(showDiscoveredDialog = true) }
    }

    fun onConnectClicked() {
        _uiState.update { it.copy(showSavedDialog = true) }
    }

    fun onSendClicked() {
        service?.sendGeoOnce()
    }

    fun onDisconnectClicked() {
        service?.disconnect()
        startedService = false
    }

    fun onDiscoveredCameraSelected(camera: DiscoveredCamera) {
        service?.selectDiscoveredCamera(camera)
        _uiState.update { it.copy(showDiscoveredDialog = false) }
    }

    private fun ensureServiceStarted() {
        val context = getApplication<Application>()
        ContextCompat.startForegroundService(
            context,
            Intent(context, CameraConnectionService::class.java).apply {
                action = CameraConnectionService.ACTION_KEEP_ALIVE
            }
        )
        startedService = true
    }

    fun onSavedCameraSelected(camera: PairedCamera) {
        ensureServiceStarted()
        service?.connectToSavedCamera(camera)
        _uiState.update { it.copy(showSavedDialog = false) }
    }

    fun onAutoExtractClicked(camera: PairedCamera) {
        ensureServiceStarted()
        service?.startAutoExtract(camera)
        _uiState.update { it.copy(showSavedDialog = false) }
    }

    fun onSetDefaultCamera(camera: PairedCamera) {
        service?.setDefaultCamera(camera)
    }

    fun onDeleteCamera(camera: PairedCamera) {
        service?.deleteCamera(camera)
    }

    fun onDismissDiscoveredDialog() {
        service?.stopScan()
        _uiState.update { it.copy(showDiscoveredDialog = false) }
    }

    fun onDismissSavedDialog() {
        _uiState.update { it.copy(showSavedDialog = false) }
    }

    data class UiState(
        val serviceBound: Boolean = false,
        val connectionState: ConnectionState = ConnectionState.Idle,
        val discoveredCameras: List<DiscoveredCamera> = emptyList(),
        val savedCameras: List<PairedCamera> = emptyList(),
        val showDiscoveredDialog: Boolean = false,
        val showSavedDialog: Boolean = false,
        val defaultCameraName: String? = null,
        val lastEvents: List<String> = emptyList(),
        val gpsState: GpsState = GpsState()
    )
}
