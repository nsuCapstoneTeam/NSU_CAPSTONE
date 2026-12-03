package com.nsu.capstone.global.alert;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class SlackWebhookClientTest {
    @Test
    void acceptsOnlySuccessfulSlackAcknowledgementAndNeverFollowsRedirects(CapturedOutput output) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<String>();
        server.createContext("/ok", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/reject", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            for (String path : List.of("ok", "reject", "redirect")) {
                try (var client = new SlackWebhookClient(
                        HttpClient.newHttpClient(),
                        URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + path),
                        Duration.ofSeconds(1))) {
                    assertEquals(path.equals("ok"), client.send("[NSU] count=240 limit=300"));
                }
            }
            assertEquals("{\"text\":\"[NSU] count=240 limit=300\"}", received.get());
            assertFalse(
                    output.getAll().contains("127.0.0.1:" + server.getAddress().getPort()));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void interruptedSendReturnsFalseAndKeepsTheInterruptStatus() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var release = new CountDownLatch(1);
        server.createContext("/stalled", exchange -> {
            try (exchange) {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try (var client = new SlackWebhookClient(
                HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/stalled"),
                Duration.ofSeconds(3))) {
            Thread.currentThread().interrupt();
            assertFalse(client.send("[NSU] interrupt-test"));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void sendWithoutWebhookReturnsFalseInsteadOfThrowing() {
        try (var client = new SlackWebhookClient(HttpClient.newHttpClient(), null, Duration.ofSeconds(1))) {
            assertFalse(client.send("[NSU] no-webhook"));
        }
    }

    @Test
    void sendReturnsFalseWithoutLoggingWhenTheTransmissionCannotStart(CapturedOutput output) {
        String previousHost = System.getProperty("https.proxyHost");
        String previousPort = System.getProperty("https.proxyPort");
        System.setProperty("https.proxyHost", "127.0.0.1");
        System.setProperty("https.proxyPort", "70000");
        // .invalid는 해석되지 않는 예약 도메인이라, proxy 설정이 무시돼도 밖으로 요청이 나가지 않는다
        try (var client = new SlackWebhookClient(
                HttpClient.newHttpClient(),
                URI.create("https://webhook.invalid/services/test-only/fake"),
                Duration.ofSeconds(1))) {
            assertFalse(client.send("[NSU] cannot-start"));
            assertFalse(output.getAll().contains("webhook.invalid"));
        } finally {
            restoreProperty("https.proxyHost", previousHost);
            restoreProperty("https.proxyPort", previousPort);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }

    @Test
    void sendsSlackControlCharactersAsEscapedPlainText() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<String>();
        server.createContext("/ok", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try (var client = new SlackWebhookClient(
                HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/ok"),
                Duration.ofSeconds(1))) {
            assertTrue(client.send("a & b <!channel> \"quoted\" \\ end\nnext"));
            assertEquals(
                    "a &amp; b &lt;!channel&gt; \"quoted\" \\ end\nnext",
                    new ObjectMapper().readTree(received.get()).get("text").asString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void totalTimeoutCoversStalledResponseBody(CapturedOutput output) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.createContext("/slow-body", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, 2);
                received.countDown();
                release.await(5, TimeUnit.SECONDS);
                exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try (var client = new SlackWebhookClient(
                HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow-body"),
                Duration.ofMillis(300))) {
            long start = System.nanoTime();
            assertFalse(client.send("[NSU] timeout-test"));
            assertEquals(0, received.getCount());
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 2000);
            assertFalse(
                    output.getAll().contains("127.0.0.1:" + server.getAddress().getPort()));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }
}
