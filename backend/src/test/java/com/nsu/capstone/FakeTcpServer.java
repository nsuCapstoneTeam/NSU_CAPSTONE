package com.nsu.capstone;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

final class FakeTcpServer implements AutoCloseable {

    enum Reply {
        HTTP_400,
        CLOSE,
        SILENT,
        SSH_BANNER
    }

    private final ServerSocket server;
    private final Reply reply;
    private final AtomicInteger accepted = new AtomicInteger();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    private FakeTcpServer(Reply reply) throws IOException {
        this.reply = reply;
        this.server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    }

    static FakeTcpServer start(Reply reply) throws IOException {
        FakeTcpServer fake = new FakeTcpServer(reply);
        Thread.ofPlatform().daemon().start(fake::acceptLoop);
        return fake;
    }

    int port() {
        return server.getLocalPort();
    }

    int acceptedCount() {
        return accepted.get();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                accepted.incrementAndGet();
                sockets.add(socket);
                Thread.ofPlatform().daemon().start(() -> answer(socket));
            } catch (IOException closed) {
                return;
            }
        }
    }

    private void answer(Socket socket) {
        try {
            switch (reply) {
                case HTTP_400 -> {
                    socket.getInputStream().read(new byte[1024]);
                    send(socket, "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n");
                    socket.close();
                }
                case CLOSE -> {
                    socket.getInputStream().read(new byte[1024]);
                    socket.close();
                }
                case SSH_BANNER -> send(socket, "SSH-2.0-OpenSSH_9.9\r\n");
                case SILENT -> {}
            }
        } catch (IOException clientHungUp) {
        }
    }

    private static void send(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : sockets) {
            socket.close();
        }
    }
}
