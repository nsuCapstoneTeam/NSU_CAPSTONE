package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/** AI 음원 서버 대역. 받은 요청을 남기고 넣어 둔 순서대로 답한다. 넣어 둔 답이 없으면 500이다. */
class FakeAudioAi implements AutoCloseable {

    final List<Request> requests = Collections.synchronizedList(new ArrayList<>());

    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();

    private final HttpServer server;

    FakeAudioAi() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 서비스 토큰 없이 부르는 인터셉터 */
    ClientHttpRequestInterceptor noToken() {
        return AiServerAuth.withoutToken().interceptorFor(baseUrl(), "music.ai-registration.base-url");
    }

    void answer(int status, String body) {
        answer(status, Map.of(), body);
    }

    void answer(int status, Map<String, String> headers, String body) {
        replies.add(exchange -> {
            headers.forEach(exchange.getResponseHeaders()::add);
            byte[] bytes = body.getBytes(UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    void answer(Reply reply) {
        replies.add(reply);
    }

    /** 상태 헤더를 보낸 뒤 약속한 길이의 본문을 다 보내지 않고 연결을 끊는다. */
    void answerThenCut(int status) {
        replies.add(exchange -> {
            exchange.sendResponseHeaders(status, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
        });
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(new Request(
                exchange.getRequestMethod(),
                exchange.getRequestURI(),
                exchange.getRequestHeaders(),
                exchange.getRequestBody().readAllBytes()));
        Reply reply = replies.poll();
        if (reply == null) {
            exchange.sendResponseHeaders(500, -1);
        } else {
            reply.write(exchange);
        }
        exchange.close();
    }

    interface Reply {
        void write(HttpExchange exchange) throws IOException;
    }

    record Request(String method, URI uri, Headers headers, byte[] body) {

        String text() {
            return new String(body, UTF_8);
        }
    }
}
