package com.example.seedingapplication

import androidx.appcompat.app.AppCompatActivity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var lengthEditText: EditText
    private lateinit var widthEditText: EditText
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var statusTextView: TextView
    private lateinit var upButton: Button
    private lateinit var downButton: Button
    private lateinit var leftButton: Button
    private lateinit var rightButton: Button
    private lateinit var seedStatusTextView: TextView

    private var isSeeding = false
    private var seedEmpty = AtomicBoolean(false)

    private lateinit var raspberryPiIP: String
    private val PORT = 65432
    private var socket: Socket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null
    private var reader: BufferedReader? = null

    private val executor = Executors.newSingleThreadExecutor()
    private var statusListenerRunning = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupButtonListeners()

        raspberryPiIP = "172.20.10.5"
        Log.d("Network", "Raspberry Pi IP set to: $raspberryPiIP")

        updateSeedStatus("CHECKING")
    }

    private fun initViews() {
        lengthEditText = findViewById(R.id.lengthEditText)
        widthEditText = findViewById(R.id.widthEditText)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        statusTextView = findViewById(R.id.statusTextView)
        upButton = findViewById(R.id.upButton)
        downButton = findViewById(R.id.downButton)
        leftButton = findViewById(R.id.leftButton)
        rightButton = findViewById(R.id.rightButton)
        seedStatusTextView = findViewById(R.id.seedStatusTextView)

        updateUIState()
    }

    private fun setupButtonListeners() {
        startButton.setOnClickListener {
            Log.d("UI", "Start button clicked")
            startSeeding()
        }

        stopButton.setOnClickListener {
            Log.d("UI", "Stop button clicked")
            stopSeeding()
        }

        upButton.setOnClickListener {
            Log.d("UI", "Up button clicked")
            handleDirection("move forward")
            sendCommand("FORWARD")
        }

        downButton.setOnClickListener {
            Log.d("UI", "Down button clicked")
            handleDirection("move back")
            sendCommand("BACKWARD")
        }

        leftButton.setOnClickListener {
            Log.d("UI", "Left button clicked")
            handleDirection("to the left")
        }

        rightButton.setOnClickListener {
            Log.d("UI", "Right button clicked")
            handleDirection("to the right")
        }
    }

    private fun startStatusListener() {
        if (statusListenerRunning.get()) return

        statusListenerRunning.set(true)
        executor.execute {
            try {
                // Create a buffered reader for line-by-line reading
                reader = BufferedReader(InputStreamReader(inputStream))

                while (statusListenerRunning.get() && socket != null && !socket!!.isClosed) {
                    // Read a line (message ends with newline)
                    val message = reader?.readLine() ?: break
                    Log.d("StatusListener", "Received: $message")

                    when {
                        message.startsWith("SEED_STATUS:") -> {
                            val status = message.substringAfter("SEED_STATUS:")
                            runOnUiThread {
                                updateSeedStatus(status)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("StatusListener", "Error in status listener: ${e.message}")
                runOnUiThread {
                    updateSeedStatus("DISCONNECTED")
                    Toast.makeText(
                        this@MainActivity,
                        "Seed status monitoring disconnected",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } finally {
                statusListenerRunning.set(false)
            }
        }
    }

    private fun stopStatusListener() {
        statusListenerRunning.set(false)
    }

    private fun updateSeedStatus(status: String) {
        when (status) {
            "NORMAL" -> {
                seedEmpty.set(false)
                seedStatusTextView.text = "✅ SEEDS AVAILABLE"
                seedStatusTextView.setTextColor(Color.GREEN)
                seedStatusTextView.textSize = 25f
                Log.d("SeedStatus", "Seeds available")
            }
            "EMPTY" -> {
                seedEmpty.set(true)
                seedStatusTextView.text = "❌ NO SEEDS!"
                seedStatusTextView.setTextColor(Color.RED)
                seedStatusTextView.textSize = 25f
                Log.d("SeedStatus", "No seeds detected")

                if (isSeeding) {
                    stopSeeding()
                    Toast.makeText(
                        this,
                        "Detected empty seeds, seeding stopped automatically",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            "CHECKING" -> {
                seedStatusTextView.text = "⏳ Checking..."
                seedStatusTextView.setTextColor(Color.GRAY)
                seedStatusTextView.textSize = 25f
            }
            "DISCONNECTED" -> {
                seedStatusTextView.text = "⚠️ Disconnected"
                seedStatusTextView.setTextColor(Color.YELLOW)
                seedStatusTextView.textSize = 25f
            }
            else -> {
                seedStatusTextView.text = "❓ UNKNOWN"
                seedStatusTextView.setTextColor(Color.GRAY)
            }
        }
    }

    private fun startSeeding() {
        Log.d("Seeding", "startSeeding called")

        if (seedEmpty.get()) {
            Toast.makeText(this, "Cannot start: No seeds in hopper!", Toast.LENGTH_LONG).show()
            return
        }

        val length = lengthEditText.text.toString()
        val width = widthEditText.text.toString()

        if (length.isEmpty() || width.isEmpty()) {
            Toast.makeText(this, "Please enter farmland parameters", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val lengthValue = length.toDouble()
            val widthValue = width.toDouble()

            if (lengthValue <= 0 || widthValue <= 0) {
                Toast.makeText(this, "Please enter valid parameters", Toast.LENGTH_SHORT).show()
                return
            }
        } catch (e: NumberFormatException) {
            Toast.makeText(this, "Please enter valid parameters", Toast.LENGTH_SHORT).show()
            return
        }

        statusTextView.text = "Connecting to Raspberry Pi..."
        updateSeedStatus("CHECKING")

        Thread {
            try {
                if (socket == null || socket!!.isClosed) {
                    Log.d("Network", "Attempting to connect to Raspberry Pi")
                    if (!connectToRaspberryPi()) {
                        runOnUiThread {
                            Toast.makeText(
                                this,
                                "Failed to connect to Raspberry Pi",
                                Toast.LENGTH_LONG
                            ).show()
                            statusTextView.text = "Connection failed"
                            updateSeedStatus("DISCONNECTED")
                        }
                        return@Thread
                    }
                }

                Log.d("Network", "Sending START command")
                sendCommand("START")

                runOnUiThread {
                    isSeeding = true
                    updateUIState()
                    statusTextView.text = "Seeding in progress"
                    Toast.makeText(this, "Seeding started", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("Network", "Error starting seeding: ${e.message}")
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Error starting seeding: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    updateSeedStatus("DISCONNECTED")
                }
            }
        }.start()
    }

    private fun stopSeeding() {
        Log.d("Seeding", "stopSeeding called")

        runOnUiThread {
            isSeeding = false
            statusTextView.text = "Stopping seeding..."
            updateUIState()
        }

        Thread {
            try {
                Log.d("Network", "Sending STOP command")
                sendCommand("STOP")

                runOnUiThread {
                    statusTextView.text = "Seeding stopped"
                    Toast.makeText(this, "Seeding stopped", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("Network", "Error stopping seeding: ${e.message}")
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Error stopping seeding: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun updateUIState() {
        startButton.isEnabled = !isSeeding && !seedEmpty.get()
        stopButton.isEnabled = isSeeding
        lengthEditText.isEnabled = !isSeeding
        widthEditText.isEnabled = !isSeeding

        upButton.isEnabled = !isSeeding
        downButton.isEnabled = !isSeeding
        leftButton.isEnabled = !isSeeding
        rightButton.isEnabled = !isSeeding

        Log.d("UI", "UI updated - Seeding: $isSeeding, SeedEmpty: ${seedEmpty.get()}")
    }

    private fun handleDirection(direction: String) {
        Toast.makeText(this, "Moving $direction", Toast.LENGTH_SHORT).show()
        statusTextView.text = "Manual control: $direction"
    }

    private fun connectToRaspberryPi(): Boolean {
        return try {
            Log.d("Network", "Creating socket connection to $raspberryPiIP:$PORT")
            socket = Socket(raspberryPiIP, PORT)
            outputStream = socket?.getOutputStream()
            inputStream = socket?.getInputStream()
            Log.d("Network", "Socket created successfully")

            startStatusListener()
            true
        } catch (e: Exception) {
            Log.e("Network", "Connection failed: ${e.message}")
            false
        }
    }

    private fun disconnectFromRaspberryPi() {
        try {
            stopStatusListener()
            outputStream?.close()
            inputStream?.close()
            reader?.close()
            socket?.close()
            Log.d("Network", "Disconnected from Raspberry Pi")
        } catch (e: IOException) {
            Log.e("Network", "Error closing connection: ${e.message}")
        }
    }

    private fun sendCommand(command: String) {
        try {
            Log.d("Network", "Sending command: $command")

            if (socket == null || socket!!.isClosed) {
                Log.e("Network", "Cannot send command: Socket is closed")
                return
            }

            if (outputStream == null) {
                Log.e("Network", "Cannot send command: OutputStream is null")
                return
            }

            // Send command with newline terminator
            outputStream?.write((command + "\n").toByteArray())
            outputStream?.flush()
            Log.d("Network", "Command sent successfully: $command")
        } catch (e: IOException) {
            Log.e("Network", "Error sending command: ${e.message}")
            runOnUiThread {
                Toast.makeText(
                    this,
                    "Error sending command: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        } catch (e: Exception) {
            Log.e("Network", "Unexpected error sending command: ${e.message}")
            runOnUiThread {
                Toast.makeText(
                    this,
                    "Unexpected error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnectFromRaspberryPi()
        executor.shutdownNow()
    }
}