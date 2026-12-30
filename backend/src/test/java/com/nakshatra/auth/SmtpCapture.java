package com.nakshatra.auth;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Minimal loopback SMTP receiver. Reads the actual envelope and MIME wire data. */
public final class SmtpCapture implements AutoCloseable {
    final ServerSocket server;
    public final Queue<MimeMessage> received = new ConcurrentLinkedQueue<>();
    final Thread thread;
    public volatile boolean unavailable;
    public volatile Exception error;

    public SmtpCapture() throws IOException {
        server = new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        thread = Thread.ofPlatform().daemon().start(this::serve);
    }

    public int port() { return server.getLocalPort(); }

    private void serve() {
        while (!server.isClosed()) {
            try (var socket = server.accept();
                 var in = new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                 var out = new PrintWriter(socket.getOutputStream(),true,StandardCharsets.US_ASCII)) {
                socket.setSoTimeout(3000);
                out.print(unavailable ? "421 unavailable\r\n" : "220 local\r\n");
                out.flush();
                if (unavailable) continue;
                for (String line; (line=in.readLine())!=null;) {
                    if (line.equals("QUIT")) {
                        out.print("221 bye\r\n");
                        out.flush();
                        break;
                    }
                    if (line.equals("DATA")) {
                        out.print("354 send\r\n");
                        out.flush();
                        var body = new StringBuilder();
                        while ((line=in.readLine())!=null && !line.equals(".")) body.append(line).append("\r\n");
                        received.add(new MimeMessage(Session.getInstance(new Properties()),
                                new ByteArrayInputStream(body.toString().getBytes(StandardCharsets.US_ASCII))));
                    }
                    out.print("250 OK\r\n");
                    out.flush();
                }
            } catch (Exception failed) {
                if (!server.isClosed()) error = failed;
            }
        }
    }

    public void close() throws IOException { server.close(); }
}
