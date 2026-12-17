package io.gatekeeper.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.gatekeeper.config.RouteConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Forwards a request to a route's upstream and streams the answer back. */
@Component
public class UpstreamProxy {

    /** Headers that must not be copied between the two hops, plus the ones the HTTP client sets itself. */
    private static final Set<String> SKIPPED_HEADERS = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer",
            "transfer-encoding", "upgrade", "host", "content-length", "expect", "x-api-key");

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    /**
     * @throws IOException if the upstream cannot be reached or fails before answering
     */
    public int forward(HttpServletRequest request, HttpServletResponse response, RouteConfig route,
                       String keyId, String userId) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri(request, route))
                .timeout(Duration.ofSeconds(30));

        for (String name : Collections.list(request.getHeaderNames())) {
            if (SKIPPED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(name))) {
                builder.header(name, value);
            }
        }
        builder.header("X-Forwarded-For", request.getRemoteAddr());
        builder.header("X-Gatekeeper-Key-Id", keyId);
        builder.header("X-Gatekeeper-User", userId);

        builder.method(request.getMethod(), bodyOf(request));

        HttpResponse<InputStream> upstream = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());

        response.setStatus(upstream.statusCode());
        upstream.headers().map().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (!SKIPPED_HEADERS.contains(lower) || lower.equals("content-length")) {
                for (String value : values) {
                    response.addHeader(name, value);
                }
            }
        });

        try (InputStream in = upstream.body(); OutputStream out = response.getOutputStream()) {
            in.transferTo(out);
        }
        return upstream.statusCode();
    }

    private static URI targetUri(HttpServletRequest request, RouteConfig route) {
        String path = request.getRequestURI();
        if (route.isStripPrefix()) {
            path = path.substring(route.getPathPrefix().length());
            if (path.isEmpty()) {
                path = "/";
            }
        }
        String base = route.getUpstream().endsWith("/")
                ? route.getUpstream().substring(0, route.getUpstream().length() - 1)
                : route.getUpstream();
        String query = request.getQueryString();
        return URI.create(base + path + (query != null ? "?" + query : ""));
    }

    private static HttpRequest.BodyPublisher bodyOf(HttpServletRequest request) {
        boolean hasBody = request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null;
        if (!hasBody) {
            return HttpRequest.BodyPublishers.noBody();
        }
        return HttpRequest.BodyPublishers.ofInputStream(() -> {
            try {
                return request.getInputStream();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /** Exposed for tests. */
    static List<String> skippedHeaders() {
        return List.copyOf(SKIPPED_HEADERS);
    }
}
