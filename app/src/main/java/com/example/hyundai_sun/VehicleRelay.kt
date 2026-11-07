package com.example.hyundai_sun

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

// 에뮬레이터 -> 태블릿으로 "키=값" 한 줄씩 보내는 단순 TCP 중계.
// 경로: 태블릿 localhost:9000 -> (adb reverse) -> PC:9000 -> (adb forward) -> 에뮬레이터:9000
const val RELAY_PORT = 9000
private const val TAG = "VehicleRelay"

/** 에뮬레이터에서 실행. 최신 상태를 보관하고 연결된 태블릿에 보낸다. */
class RelayServer {
    private val state = ConcurrentHashMap<String, String>()
    private val clients = CopyOnWriteArrayList<PrintWriter>()
    private val sender = Executors.newSingleThreadExecutor()
    @Volatile private var serverSocket: ServerSocket? = null

    fun start() {
        thread(name = "relay-server") {
            try {
                ServerSocket(RELAY_PORT).use { server ->
                    serverSocket = server
                    while (!server.isClosed) {
                        val out = PrintWriter(server.accept().getOutputStream(), true)
                        out.println("hello=1") // 접속 확인용
                        state.forEach { (k, v) -> out.println("$k=$v") }
                        clients += out
                    }
                }
            } catch (e: Exception) {
                Log.i(TAG, "server stopped: ${e.message}")
            }
        }
    }

    fun publish(key: String, value: String) {
        if (state.put(key, value) == value) return // 바뀐 값만 보낸다
        // 한 스레드에서 순서대로 보낸다. 메시지마다 스레드를 만들면 "확인 중..."이 결과보다 늦게 도착할 수 있다.
        sender.execute {
            clients.forEach { out ->
                out.println("$key=$value")
                if (out.checkError()) clients -= out
            }
        }
    }

    fun stop() {
        sender.shutdown()
        serverSocket?.close()
        clients.forEach { it.close() }
    }
}

/** 태블릿에서 실행. 끊기면 2초마다 다시 접속한다. */
class RelayClient(
    private val onConnectionChanged: (Boolean) -> Unit,
    private val onValue: (key: String, value: String) -> Unit,
) {
    @Volatile private var running = true
    @Volatile private var socket: Socket? = null

    fun start() {
        thread(name = "relay-client") {
            while (running) {
                try {
                    Socket().use { s ->
                        socket = s
                        s.connect(InetSocketAddress("127.0.0.1", RELAY_PORT), 2000)
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        var connected = false
                        while (running) {
                            val line = reader.readLine() ?: break
                            if (!connected) { connected = true; onConnectionChanged(true) }
                            val (k, v) = line.split("=", limit = 2).takeIf { it.size == 2 } ?: continue
                            if (k != "hello") onValue(k, v)
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "connect failed: ${e.message}")
                }
                onConnectionChanged(false)
                if (running) Thread.sleep(2000)
            }
        }
    }

    fun stop() {
        running = false
        socket?.close()
    }
}
