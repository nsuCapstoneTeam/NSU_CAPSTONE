package com.nsu.capstone.global.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 깨진 전송으로 폼 요청을 보낸다(ADR request_body_limit/01 테스트 기준 10·11·13). {@link RawSocket}은 본문을 한꺼번에 보내고 서버가 닫을 때까지
 * 읽는다. 여기서는 본문을 덜 보내고 보내기를 끝내거나(half-close), 덜 보낸 채 연결을 열어 두고 응답이 오는지 본다.
 */
final class BrokenFormTransport {

    static final String FORM = "application/x-www-form-urlencoded";

    /** 서버가 응답하지 않으면 테스트가 매달리지 않고 실패하게 하는 시간이다. */
    private static final int READ_TIMEOUT_MILLIS = 10_000;

    private static final Pattern CONTENT_LENGTH = Pattern.compile("(?im)^content-length:\\s*(\\d+)\\s*$");

    private BrokenFormTransport() {}

    /** 폼 요청의 머리말. framing은 {@code Content-Length: 100}이나 {@code Transfer-Encoding: chunked}처럼 본문의 길이를 밝히는 줄이다. */
    static byte[] head(String method, String path, String authorization, String framing) {
        StringBuilder head = new StringBuilder(method + " " + path + " HTTP/1.1\r\nHost: localhost\r\n")
                .append("Content-Type: ")
                .append(FORM)
                .append("\r\n");
        if (authorization != null) {
            head.append("Authorization: ").append(authorization).append("\r\n");
        }
        head.append("Connection: close\r\n").append(framing).append("\r\n\r\n");
        return head.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** 머리말과 본문을 보내고 보내기를 끝낸 뒤(half-close) 서버가 닫을 때까지 읽는다. 응답이 없으면 null이다. */
    static RawSocket.Response sendThenEnd(int port, byte[] head, byte[] payload) throws IOException {
        try (Socket socket = open(port)) {
            write(socket, head, payload);
            socket.shutdownOutput();
            return parseFirst(readUntilClosed(socket.getInputStream()));
        }
    }

    /** 머리말과 본문을 보내고 보내기를 끝내지 않은 채, 서버가 연결을 닫을 때까지 읽는다. 응답이 없으면 null이다. */
    static RawSocket.Response sendThenWaitForClose(int port, byte[] head, byte[] payload) throws IOException {
        try (Socket socket = open(port)) {
            write(socket, head, payload);
            return parseFirst(readUntilClosed(socket.getInputStream()));
        }
    }

    /**
     * 머리말과 본문을 보낸 뒤 더 보내지 않고 연결을 열어 둔다. 응답 하나가 다 오면 닫는다. 서버가 연결 시간 제한을 기다리면 이 호출이 그만큼 걸리므로, 시간 제한을 기다리지
     * 않고 바로 답하는지 확인하는 데 쓴다.
     */
    static RawSocket.Response sendThenStall(int port, byte[] head, byte[] payload) throws IOException {
        try (Socket socket = open(port)) {
            write(socket, head, payload);
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            while (!isComplete(received.toByteArray())) {
                int read = in.read(chunk);
                if (read == -1) {
                    break;
                }
                received.write(chunk, 0, read);
            }
            return parseFirst(received.toByteArray());
        }
    }

    private static Socket open(int port) throws IOException {
        Socket socket = new Socket("localhost", port);
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        return socket;
    }

    private static void write(Socket socket, byte[] head, byte[] payload) throws IOException {
        socket.getOutputStream().write(head);
        socket.getOutputStream().write(payload);
        socket.getOutputStream().flush();
    }

    /** 서버가 닫을 때까지 읽는다. 서버가 연결을 끊어 읽기가 실패하면 그때까지 받은 바이트만 돌려준다. */
    private static byte[] readUntilClosed(InputStream in) throws IOException {
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        try {
            int read;
            while ((read = in.read(chunk)) != -1) {
                received.write(chunk, 0, read);
            }
        } catch (SocketTimeoutException e) {
            throw e;
        } catch (IOException e) {
            // 서버가 연결을 끊었다. 받은 만큼만 본다
        }
        return received.toByteArray();
    }

    /** 머리말이 끝났고 본문이 Content-Length나 마지막 청크까지 왔는지 본다. 둘 다 아니면 닫힐 때까지 온 것이 응답이다. */
    private static boolean isComplete(byte[] raw) {
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        int headEnd = text.indexOf("\r\n\r\n");
        if (headEnd < 0) {
            return false;
        }
        String head = text.substring(0, headEnd).toLowerCase(Locale.ROOT);
        if (head.contains("transfer-encoding: chunked")) {
            return text.endsWith("0\r\n\r\n");
        }
        Matcher length = CONTENT_LENGTH.matcher(text.substring(0, headEnd));
        return length.find() && raw.length >= headEnd + 4 + Integer.parseInt(length.group(1));
    }

    private static RawSocket.Response parseFirst(byte[] raw) {
        if (raw.length == 0) {
            return null;
        }
        List<RawSocket.Response> responses = RawSocket.parse(raw);
        return responses.get(0);
    }
}
