package com.ferreirapablo.coverhack;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Direct client for coverhackd's control socket on 127.0.0.1:47111. */
public final class DaemonClient {
    public static final int PORT = 47111;

    private DaemonClient() {
    }

    /** Returns the first reply line, or null when the daemon is not reachable. */
    public static String send(String command, int timeoutMs) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", PORT), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            OutputStream os = socket.getOutputStream();
            os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            return reader.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    public static boolean ping() {
        return "pong".equals(send("ping", 350));
    }

    public static String status() {
        return send("status", 500);
    }

    public static boolean isRunning() {
        return status() != null;
    }
}
