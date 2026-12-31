package com.huddle.app.nearby

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import com.huddle.app.permissions.NearbyPermissions
import com.huddle.core.port.IncomingFile
import com.huddle.core.port.Transport
import com.huddle.core.port.TransportEvent
import com.huddle.core.port.TransportException
import com.huddle.core.port.TransportProblem
import com.huddle.core.protocol.toHex
import com.huddle.core.rules.FileRules
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Real device-to-device networking through Google Nearby Connections, in a P2P_STAR topology.
 * This is the only class in the app that touches the radios.
 */
@SuppressLint("MissingPermission") // checkReady() verifies permissions before every start.
class NearbyTransport(private val context: Context) : Transport {
    private val client = Nearby.getConnectionsClient(context)

    @Volatile
    private var listener: ((TransportEvent) -> Unit)? = null

    private val handshakes = ConcurrentHashMap<String, ConnectionInfo>()
    private val prepared = ConcurrentHashMap<Long, Payload>()
    private val incoming = ConcurrentHashMap<Pair<String, Long>, Payload>()

    override fun setListener(listener: ((TransportEvent) -> Unit)?) {
        this.listener = listener
    }

    private fun emit(event: TransportEvent) {
        listener?.invoke(event)
    }

    private val connections = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // The radio link is accepted here. Joining the room is decided afterwards, over the
            // encrypted link, by the join policy and the teacher.
            handshakes[endpointId] = info
            client.acceptConnection(endpointId, payloads).addOnFailureListener {
                handshakes.remove(endpointId)
                emit(TransportEvent.ConnectFailed(endpointId))
            }
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            val info = handshakes.remove(endpointId)
            if (resolution.status.isSuccess && info != null) {
                emit(TransportEvent.Connected(endpointId, info.rawAuthenticationToken, info.authenticationDigits))
            } else {
                emit(TransportEvent.ConnectFailed(endpointId))
            }
        }

        override fun onDisconnected(endpointId: String) {
            incoming.keys.filter { it.first == endpointId }.forEach(incoming::remove)
            emit(TransportEvent.Disconnected(endpointId))
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId == SERVICE_ID) emit(TransportEvent.RoomFound(endpointId, info.endpointInfo))
        }

        override fun onEndpointLost(endpointId: String) = emit(TransportEvent.RoomLost(endpointId))
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> payload.asBytes()?.let { emit(TransportEvent.BytesReceived(endpointId, it)) }
                // Not complete yet. onPayloadTransferUpdate says when.
                Payload.Type.FILE -> incoming[endpointId to payload.id] = payload
                else -> client.cancelPayload(payload.id)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val key = endpointId to update.payloadId
            val state = when (update.status) {
                PayloadTransferUpdate.Status.IN_PROGRESS -> TransportEvent.Progress.State.RUNNING
                PayloadTransferUpdate.Status.SUCCESS -> {
                    incoming.remove(key)?.let {
                        emit(TransportEvent.FileReceived(endpointId, update.payloadId, NearbyFile(context, it)))
                    }
                    TransportEvent.Progress.State.SUCCESS
                }
                else -> {
                    incoming.remove(key)
                    TransportEvent.Progress.State.FAILED
                }
            }
            emit(
                TransportEvent.Progress(
                    endpointId, update.payloadId, update.bytesTransferred, update.totalBytes, state,
                ),
            )
        }
    }

    override suspend fun startAdvertising(info: ByteArray) {
        checkReady()
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        client.startAdvertising(info, SERVICE_ID, connections, options)
            .await(ignore = ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING)
    }

    override suspend fun startDiscovery() {
        checkReady()
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        client.startDiscovery(SERVICE_ID, discovery, options)
            .await(ignore = ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING)
    }

    override fun stopAdvertising() = client.stopAdvertising()

    override fun stopDiscovery() = client.stopDiscovery()

    override suspend fun connect(endpointId: String) {
        // A neutral name. The student's real name is only sent over the encrypted link.
        client.requestConnection("huddle", endpointId, connections).await()
    }

    override fun disconnect(endpointId: String) = client.disconnectFromEndpoint(endpointId)

    override fun stopAll() {
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        handshakes.clear()
        prepared.clear()
        incoming.clear()
    }

    override suspend fun sendBytes(endpointId: String, bytes: ByteArray): Long =
        send(endpointId, Payload.fromBytes(bytes))

    override suspend fun prepareFile(file: File): Long = withContext(Dispatchers.IO) {
        val payload = try {
            Payload.fromFile(file)
        } catch (e: FileNotFoundException) {
            throw TransportException(TransportProblem.UNKNOWN, e)
        }
        prepared[payload.id] = payload
        payload.id
    }

    override suspend fun sendPrepared(endpointId: String, payloadId: Long) {
        val payload = prepared.remove(payloadId) ?: throw TransportException(TransportProblem.UNKNOWN)
        send(endpointId, payload)
    }

    override fun cancel(payloadId: Long) {
        client.cancelPayload(payloadId)
    }

    /** Does not wait. The outcome arrives as a Progress event, including refusal by the API. */
    private fun send(endpointId: String, payload: Payload): Long {
        client.sendPayload(endpointId, payload).addOnFailureListener {
            emit(
                TransportEvent.Progress(endpointId, payload.id, 0, 0, TransportEvent.Progress.State.FAILED),
            )
        }
        return payload.id
    }

    private fun checkReady() {
        val problem = when {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) != ConnectionResult.SUCCESS ->
                TransportProblem.PLAY_SERVICES_MISSING
            !NearbyPermissions.granted(context) -> TransportProblem.PERMISSION_MISSING
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true ->
                TransportProblem.BLUETOOTH_OFF
            NearbyPermissions.needsLocationSwitch &&
                !LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)) ->
                TransportProblem.LOCATION_OFF
            else -> null
        }
        if (problem != null) throw TransportException(problem)
    }

    private suspend fun Task<Void>.await(ignore: Int? = null) = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(Unit) }
        addOnCanceledListener { continuation.cancel() }
        addOnFailureListener { error ->
            val code = (error as? ApiException)?.statusCode
            if (code != null && code == ignore) {
                continuation.resume(Unit)
            } else {
                val problem = when (code) {
                    ConnectionsStatusCodes.STATUS_RADIO_ERROR -> TransportProblem.RADIO_ERROR
                    else -> TransportProblem.UNKNOWN
                }
                continuation.resumeWithException(TransportException(problem, error))
            }
        }
    }

    companion object {
        /** Only phones using the same id can see each other. Change it if the protocol changes. */
        const val SERVICE_ID = "com.huddle.app.v1"
    }
}

/** Play services saves incoming files to shared storage. We copy them in and delete that copy. */
private class NearbyFile(private val context: Context, private val payload: Payload) : IncomingFile {

    override suspend fun saveTo(target: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            target.parentFile?.mkdirs()
            open().use { input ->
                DigestOutputStream(target.outputStream(), digest).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > FileRules.MAX_BYTES) throw IOException("File too large")
                        output.write(buffer, 0, count)
                    }
                }
            }
        } catch (e: SecurityException) {
            throw IOException(e)
        } finally {
            deleteOriginal()
        }
        digest.digest().toHex()
    }

    override suspend fun discard() = withContext(Dispatchers.IO) { deleteOriginal() }

    private fun open(): InputStream {
        val file = payload.asFile() ?: throw IOException("Not a file payload")
        val uri = file.asUri()
        return if (uri != null) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open received file")
        } else {
            ParcelFileDescriptor.AutoCloseInputStream(file.asParcelFileDescriptor())
        }
    }

    private fun deleteOriginal() {
        val uri = payload.asFile()?.asUri() ?: return
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: RuntimeException) {
            // Some providers refuse. The verified copy is already in app storage.
        }
    }
}
