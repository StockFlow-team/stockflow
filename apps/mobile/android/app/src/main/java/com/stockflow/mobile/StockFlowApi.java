package com.stockflow.mobile;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "StockFlowApi")
public class StockFlowApi extends Plugin {
    private final ExecutorService requests = Executors.newFixedThreadPool(3);

    private static final String UUID = "[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}";
    private static final String BATCH = "/api/expiration/batches/" + UUID;
    private static final String PAGE = "\\?limit=(?:[1-9]\\d?|100)&offset=(?:0|[1-9]\\d{0,3}|10000)";
    private static final String FILTERS = "/api/expiration/batches" + PAGE + "(?:&productId=" + UUID + ")?"
        + "(?:&status=(?:VALID|EXPIRING_SOON|EXPIRES_TODAY|EXPIRED|CLOSED))?";
    private static final String ALERTS = "/api/alerts" + PAGE + "(?:&status=(?:OPEN|ACKNOWLEDGED|RESOLVED))?";
    private static final String SUGGESTIONS = "/api/replenishment/suggestions";
    private static final String SUGGESTION_LIST = SUGGESTIONS + PAGE
        + "(?:&status=(?:PENDING|ACCEPTED|DISMISSED|CLOSED))?";
    private static final String LISTS = "/api/(?:inventory/items|inventory/movements|monitoring/rules"
        + "|notifications|replenishment/targets)" + PAGE;
    private static final String SETTINGS = "/api/(?:expiration|monitoring|notifications|replenishment)/settings";
    private static final String PRODUCT_LIMIT = "/api/(?:monitoring/rules|replenishment/targets)/" + UUID;

    private static boolean anonymous(String method, String path) {
        return method.equals("POST") && (path.equals("/api/identity/login") || path.equals("/api/identity/register"));
    }

    private static boolean supports(String method, String path) {
        return switch (method) {
            case "GET" -> path.matches("/api/catalog/products\\?limit=[1-9][0-9]*&offset=[0-9]+")
                || path.equals("/api/identity/me") || path.equals("/api/expiration/summary")
                || path.matches(SETTINGS) || path.matches(FILTERS) || path.matches(BATCH)
                || path.equals("/api/alerts/summary") || path.matches(ALERTS)
                || path.matches(SUGGESTION_LIST) || path.matches(LISTS);
            case "POST" -> anonymous(method, path) || path.equals("/api/expiration/batches")
                || path.matches("/api/alerts/" + UUID + "/acknowledge")
                || path.matches(SUGGESTIONS + "/" + UUID + "/(?:accept|dismiss)")
                || path.matches(BATCH + "/close") || path.equals("/api/catalog/products") || path.equals("/api/inventory/movements");
            case "PUT" -> path.matches(SETTINGS) || path.matches(BATCH) || path.matches(PRODUCT_LIMIT)
                || path.matches("/api/catalog/products/[a-zA-Z0-9_-]+");
            case "DELETE" -> path.matches(PRODUCT_LIMIT);
            default -> false;
        };
    }

    @PluginMethod
    public void request(PluginCall call) {
        String method = call.getString("method", "");
        String path = call.getString("path", "");
        String authorization = call.getString("authorization", "");
        String body = call.getString("body");
        if (!supports(method, path)) {
            respond(call, 403, "", "");
            return;
        }
        boolean publicRequest = anonymous(method, path);
        if (!publicRequest && !authorization.matches("Bearer [a-zA-Z0-9._~-]+")) {
            respond(call, 401, "", "");
            return;
        }
        boolean withoutBody = method.equals("GET") || method.equals("DELETE");
        if (withoutBody != (body == null) || (body != null && body.length() > 65536)) {
            respond(call, 400, "", "");
            return;
        }

        requests.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(BuildConfig.API_ORIGIN + path);
                if (!url.getProtocol().equals("https") && !(BuildConfig.DEBUG && BuildConfig.BUILD_TYPE.equals("local"))) {
                    respond(call, 403, "", "");
                    return;
                }
                connection = (HttpURLConnection) url.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(30000);
                connection.setRequestMethod(method);
                connection.setRequestProperty("Accept", "application/json");
                if (!publicRequest) connection.setRequestProperty("Authorization", authorization);
                if (body != null) {
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(bytes.length);
                    connection.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream output = connection.getOutputStream()) {
                        output.write(bytes);
                    }
                }

                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    respond(call, 502, "", "");
                    return;
                }
                String type = connection.getHeaderField("Content-Type");
                try (InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                    respond(call, status, type == null ? "" : type, readBody(input));
                }
            } catch (SocketTimeoutException timeout) {
                respond(call, 504, "", "");
            } catch (IOException failure) {
                respond(call, 503, "", "");
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private static String readBody(InputStream input) throws IOException {
        if (input == null) return "";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > 8 * 1024 * 1024) throw new IOException();
            bytes.write(buffer, 0, count);
        }
        return bytes.toString("UTF-8");
    }

    private static void respond(PluginCall call, int status, String type, String body) {
        JSObject result = new JSObject();
        result.put("status", status);
        result.put("contentType", type);
        result.put("body", body);
        call.resolve(result);
    }

    @Override
    protected void handleOnDestroy() {
        requests.shutdownNow();
        super.handleOnDestroy();
    }
}
