package com.example.chisx

import android.Manifest
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.webrtc.*

class CallActivity : AppCompatActivity() {

    private lateinit var localView: SurfaceViewRenderer
    private lateinit var remoteView: SurfaceViewRenderer
    private lateinit var tvCallStatus: TextView
    private lateinit var tvNetworkTier: TextView
    private lateinit var btnMute: ImageButton
    private lateinit var btnVideo: ImageButton
    private lateinit var btnFlip: ImageButton
    private lateinit var btnEnd: ImageButton

    private var webRTCManager: WebRTCManager? = null
    private var signalingClient: SignalingClient? = null

    private lateinit var myId: String
    private lateinit var remoteId: String
    private var isCaller = false
    private var isAudioMuted = false
    private var isVideoOff = false

    // Adaptive quality state
    private var currentTier = 3
    private var stableTierCount = 0
    private val UPGRADE_STABLE_COUNT = 4  // 4 × 2s = 8s before upgrading

    companion object {
        private const val PERMISSION_REQUEST = 100
        private const val SIGNALING_URL = "wss://YOUR_RAILWAY_URL/ws"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)

        myId = intent.getStringExtra(MainActivity.EXTRA_MY_ID) ?: return finish()
        remoteId = intent.getStringExtra(MainActivity.EXTRA_REMOTE_ID) ?: return finish()
        isCaller = intent.getBooleanExtra(MainActivity.EXTRA_IS_CALLER, true)

        localView = findViewById(R.id.localView)
        remoteView = findViewById(R.id.remoteView)
        tvCallStatus = findViewById(R.id.tvCallStatus)
        tvNetworkTier = findViewById(R.id.tvNetworkTier)
        btnMute = findViewById(R.id.btnMute)
        btnVideo = findViewById(R.id.btnVideo)
        btnFlip = findViewById(R.id.btnFlip)
        btnEnd = findViewById(R.id.btnEnd)

        btnMute.setOnClickListener {
            isAudioMuted = !isAudioMuted
            webRTCManager?.toggleAudio(isAudioMuted)
            btnMute.alpha = if (isAudioMuted) 0.4f else 1.0f
        }
        btnVideo.setOnClickListener {
            isVideoOff = !isVideoOff
            webRTCManager?.toggleVideo(isVideoOff)
            btnVideo.alpha = if (isVideoOff) 0.4f else 1.0f
        }
        btnFlip.setOnClickListener { webRTCManager?.switchCamera() }
        btnEnd.setOnClickListener { endCall() }

        checkPermissionsAndStart()
    }

    private fun checkPermissionsAndStart() {
        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) startWebRTC()
        else ActivityCompat.requestPermissions(this, missing.toTypedArray(), PERMISSION_REQUEST)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
            startWebRTC()
        else { toast("Camera and microphone permission required"); finish() }
    }

    private fun startWebRTC() {
        signalingClient = SignalingClient(SIGNALING_URL, myId, object : SignalingClient.Listener {
            override fun onIncomingCall(fromId: String) {
                runOnUiThread { tvCallStatus.text = "Incoming call from $fromId" }
            }
            override fun onOfferReceived(fromId: String, sdp: String) {
                webRTCManager?.setRemoteDescription(
                    SessionDescription(SessionDescription.Type.OFFER, sdp)
                )
                webRTCManager?.createAnswer { answer ->
                    signalingClient?.sendAnswer(fromId, answer.description)
                    runOnUiThread { tvCallStatus.text = "Connected" }
                }
            }
            override fun onAnswerReceived(sdp: String) {
                webRTCManager?.setRemoteDescription(
                    SessionDescription(SessionDescription.Type.ANSWER, sdp)
                )
                runOnUiThread { tvCallStatus.text = "Connected" }
            }
            override fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
                webRTCManager?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
            }
            override fun onHangUp() { runOnUiThread { endCall() } }
            override fun onError(message: String) {
                if (message == "registered") {
                    runOnUiThread { tvCallStatus.text = "Connected to server" }
                    if (isCaller) initiateCall()
                } else {
                    runOnUiThread { tvCallStatus.text = "Error: $message" }
                }
            }
        })

        webRTCManager = WebRTCManager(
            context = this,
            localView = localView,
            remoteView = remoteView,
            onIceCandidate = { candidate ->
                signalingClient?.sendIceCandidate(
                    remoteId,
                    candidate.sdpMid ?: "",
                    candidate.sdpMLineIndex,
                    candidate.sdp ?: ""
                )
            },
            onRemoteStream = {}
        )

        webRTCManager?.createPeerConnection()
        signalingClient?.connect()
        setupNetworkMonitoring()
    }

    private fun initiateCall() {
        signalingClient?.sendCall(remoteId)
        webRTCManager?.createOffer { sdp ->
            signalingClient?.sendOffer(remoteId, sdp.description)
        }
        runOnUiThread { tvCallStatus.text = "Calling $remoteId..." }
    }

    private fun setupNetworkMonitoring() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val bwMbps = caps.linkUpstreamBandwidthKbps / 1000.0
                val newTier = AdaptiveQuality.getTier(bwMbps, 0.0, 0.0)

                // Hysteresis: upgrade slowly, downgrade instantly
                if (newTier < currentTier) {
                    currentTier = newTier
                    stableTierCount = 0
                    applyTier(currentTier)
                } else if (newTier > currentTier) {
                    stableTierCount++
                    if (stableTierCount >= UPGRADE_STABLE_COUNT) {
                        currentTier = newTier
                        stableTierCount = 0
                        applyTier(currentTier)
                    }
                } else {
                    stableTierCount = 0
                }
            }
        })
    }

    private fun applyTier(tier: Int) {
        val profile = AdaptiveQuality.getProfile(tier)
        webRTCManager?.applyQualityProfile(profile)
        runOnUiThread { tvNetworkTier.text = profile.label }
    }

    private fun endCall() {
        signalingClient?.sendHangUp(remoteId)
        signalingClient?.disconnect()
        webRTCManager?.destroy()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        webRTCManager?.destroy()
        signalingClient?.disconnect()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
