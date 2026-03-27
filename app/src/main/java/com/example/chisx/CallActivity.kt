package com.example.chisx

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.webrtc.*

class CallActivity : AppCompatActivity(), SignalingClient.SignalingListener {

    private lateinit var localView: SurfaceViewRenderer
    private lateinit var remoteView: SurfaceViewRenderer
    private lateinit var startBtn: Button
    private lateinit var joinBtn: Button
    private lateinit var roomInput: EditText
    private lateinit var muteBtn: Button
    private lateinit var videoBtn: Button
    private lateinit var flipBtn: Button
    private lateinit var endBtn: Button

    private var webRTCManager: WebRTCManager? = null
    private var signalingClient: SignalingClient? = null
    private var isJoin = false
    private var isAudioMuted = false
    private var isVideoPaused = false

    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var networkCallback: ConnectivityManager.NetworkCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        localView = findViewById(R.id.localView)
        remoteView = findViewById(R.id.remoteView)
        startBtn = findViewById(R.id.startBtn)
        joinBtn = findViewById(R.id.joinBtn)
        roomInput = findViewById(R.id.meetingIdInput)
        muteBtn = findViewById(R.id.muteBtn)
        videoBtn = findViewById(R.id.videoBtn)
        flipBtn = findViewById(R.id.flipBtn)
        endBtn = findViewById(R.id.endBtn)

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        } else {
            initWebRTC()
            setupNetworkMonitoring()
        }

        startBtn.setOnClickListener {
            val roomId = roomInput.text.toString()
            if (roomId.isNotEmpty()) {
                startBtn.isEnabled = false
                joinBtn.isEnabled = false
                isJoin = false
                startCall(roomId)
            } else {
                Toast.makeText(this, "Enter Room ID", Toast.LENGTH_SHORT).show()
            }
        }

        joinBtn.setOnClickListener {
            val roomId = roomInput.text.toString()
            if (roomId.isNotEmpty()) {
                startBtn.isEnabled = false
                joinBtn.isEnabled = false
                isJoin = true
                startCall(roomId)
            } else {
                Toast.makeText(this, "Enter Room ID", Toast.LENGTH_SHORT).show()
            }
        }

        muteBtn.setOnClickListener {
            isAudioMuted = !isAudioMuted
            webRTCManager?.toggleAudio(isAudioMuted)
            muteBtn.text = if (isAudioMuted) "Unmute" else "Mute"
        }

        videoBtn.setOnClickListener {
            isVideoPaused = !isVideoPaused
            webRTCManager?.toggleVideo(isVideoPaused)
            videoBtn.text = if (isVideoPaused) "Video On" else "Video Off"
        }

        flipBtn.setOnClickListener {
            webRTCManager?.switchCamera()
        }

        endBtn.setOnClickListener {
            webRTCManager?.endCall()
            startBtn.isEnabled = true
            joinBtn.isEnabled = true
            remoteView.clearImage()
        }
    }

    private fun setupNetworkMonitoring() {
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                super.onCapabilitiesChanged(network, networkCapabilities)
                val upstreamKbps = networkCapabilities.linkUpstreamBandwidthKbps
                val upstreamMbps = upstreamKbps / 1000.0

                runOnUiThread {
                    webRTCManager?.adjustQuality(upstreamMbps)
                }
            }
        }
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::connectivityManager.isInitialized && ::networkCallback.isInitialized) {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        }
        webRTCManager?.destroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            initWebRTC()
            setupNetworkMonitoring()
        }
    }

    private fun initWebRTC() {
        val observer = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                signalingClient?.sendIceCandidate(candidate, isJoin)
            }
            override fun onAddStream(stream: MediaStream) {}
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                runOnUiThread {
                    val track = receiver?.track()
                    if (track is VideoTrack) {
                        track.addSink(remoteView)
                    }
                }
            }
        }

        webRTCManager = WebRTCManager(this, localView, remoteView, observer)
    }

    private fun startCall(roomId: String) {
        signalingClient = SignalingClient(roomId, this)
        webRTCManager?.createPeerConnection()
        signalingClient?.listenForIceCandidates(isJoin)

        if (!isJoin) {
            webRTCManager?.createOffer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) {
                    webRTCManager?.setLocalDescription(desc)
                    signalingClient?.sendOffer(desc)
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(p0: String?) {}
                override fun onSetFailure(p0: String?) {}
            })
        }
    }

    override fun onOfferReceived(description: SessionDescription) {
        if (isJoin) {
            webRTCManager?.setRemoteDescription(description)
            webRTCManager?.createAnswer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) {
                    webRTCManager?.setLocalDescription(desc)
                    signalingClient?.sendAnswer(desc)
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(p0: String?) {}
                override fun onSetFailure(p0: String?) {}
            })
        }
    }

    override fun onAnswerReceived(description: SessionDescription) {
        if (!isJoin) {
            webRTCManager?.setRemoteDescription(description)
        }
    }

    override fun onIceCandidateReceived(candidate: IceCandidate) {
        webRTCManager?.addIceCandidate(candidate)
    }
}