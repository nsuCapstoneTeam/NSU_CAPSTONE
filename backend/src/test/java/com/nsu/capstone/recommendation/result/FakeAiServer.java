package com.nsu.capstone.recommendation.result;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** AI 서버 대신 127.0.0.1에서 응답하는 시험용 서버. 응답은 넣은 순서대로 쓰고, 마지막 하나는 계속 쓴다. */
final class FakeAiServer implements AutoCloseable {

    record RecordedRequest(
            String method,
            String path,
            String contentType,
            String requestId,
            String upgrade,
            String authorization,
            String body) {}

    interface Reply {
        void send(HttpExchange exchange) throws IOException, InterruptedException;
    }

    private final HttpServer server;
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();

    FakeAiServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(handlers);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void respond(int status, String body) {
        replies.add(exchange -> write(exchange, status, body));
    }

    void reply(Reply reply) {
        replies.add(reply);
    }

    /** 헤더와 본문 앞부분만 보낸 뒤 멈춘다. */
    static void writeThenStall(HttpExchange exchange, int status, String bodyStart)
            throws IOException, InterruptedException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, 0);
        OutputStream out = exchange.getResponseBody();
        out.write(bodyStart.getBytes(StandardCharsets.UTF_8));
        out.flush();
        stall();
    }

    /** 시험이 끝나 서버를 닫을 때까지 아무것도 더 보내지 않는다. */
    static void stall() throws InterruptedException {
        Thread.sleep(Duration.ofSeconds(30));
    }

    /** 여러 시험이 서버 하나를 같이 쓸 때 앞 시험의 응답과 요청 기록을 지운다. */
    void reset() {
        replies.clear();
        requests.clear();
    }

    List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    static void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(new RecordedRequest(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getRawPath(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("X-Request-Id"),
                exchange.getRequestHeaders().getFirst("Upgrade"),
                exchange.getRequestHeaders().getFirst("Authorization"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        Reply reply = replies.size() > 1 ? replies.poll() : replies.peek();
        try {
            reply.send(exchange);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException clientGone) {
            // 시간 초과로 클라이언트가 먼저 끊은 경우다.
        } finally {
            exchange.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
        handlers.shutdownNow();
    }
}
