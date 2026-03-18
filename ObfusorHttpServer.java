import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * HTTP Server that exposes Obfusor functionality via REST API.
 * Binds to 0.0.0.0 for LAN access.
 */
public class ObfusorHttpServer {
    private static final int DEFAULT_PORT = 8080;
    private static final String API_TOKEN = generateToken(); // Simple token-based validation
    private static final ExecutorService executor = Executors.newFixedThreadPool(10);
    
    // Input validation patterns
    private static final Pattern FILENAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+\\.(java|py|obf)$");
    private static final int MAX_FILE_SIZE = 10 * 1024 * 1024; // 10MB
    
    public static void main(String[] args) throws Exception {
        int port = DEFAULT_PORT;
        if (args.length >= 1) {
            try { port = Integer.parseInt(args[0]); } catch (NumberFormatException ignored) {}
        }
        
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        
        // API endpoints
        server.createContext("/api/encrypt", new EncryptHandler());
        server.createContext("/api/decrypt-exec", new DecryptExecHandler());
        server.createContext("/api/decrypt-exec-interactive", new DecryptExecInteractiveHandler());
        server.createContext("/api/process/input", new ProcessInputHandler());
        server.createContext("/api/process/output", new ProcessOutputHandler());
        server.createContext("/api/process/status", new ProcessStatusHandler());
        server.createContext("/api/process/stop", new ProcessStopHandler());
        server.createContext("/api/health", new HealthHandler());
        server.createContext("/api/token", new TokenHandler());
        
        // Serve static frontend (optional, can also serve from separate web server)
        server.createContext("/", new StaticFileHandler());
        
        server.setExecutor(executor);
        
        String localIP = getLocalIP();
        System.out.println("╔════════════════════════════════════════════════════════╗");
        System.out.println("║     OBFUSOR HTTP SERVER - REST API ENGINE             ║");
        System.out.println("╚════════════════════════════════════════════════════════╝");
        System.out.println("Server running on:");
        System.out.println("  Local:  http://localhost:" + port);
        System.out.println("  LAN:    http://" + localIP + ":" + port);
        System.out.println("  Token:  " + API_TOKEN);
        System.out.println("Press CTRL+C to stop.");
        System.out.println();
        
        server.start();
    }
    
    private static String generateToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
    
    private static String getLocalIP() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (iface.isLoopback() || !iface.isUp()) continue;
                
                Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            // Fallback
        }
        return "127.0.0.1";
    }
    
    private static boolean validateToken(HttpExchange exchange) {
        String token = exchange.getRequestHeaders().getFirst("X-API-Token");
        return API_TOKEN.equals(token);
    }
    
    private static void addCors(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type, X-API-Token");
        headers.set("Access-Control-Max-Age", "3600");
    }
    
    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            return baos.toString(StandardCharsets.UTF_8);
        }
    }
    
    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
    
    private static String sanitizeFilename(String filename) {
        if (filename == null) return null;
        // Remove path traversal and dangerous characters
        return filename.replaceAll("[^a-zA-Z0-9._-]", "").replaceAll("\\.\\.", "");
    }
    
    // Health check endpoint
    private static class HealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            sendJson(exchange, 200, "{\"status\":\"ok\",\"service\":\"Obfusor API\"}");
        }
    }
    
    // Token endpoint (returns current API token)
    private static class TokenHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            sendJson(exchange, 200, "{\"token\":\"" + API_TOKEN + "\"}");
        }
    }
    
    // Encryption endpoint
    private static class EncryptHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String body = readBody(exchange);
                Map<String, String> params = parseJson(body);
                
                String contentB64 = params.get("content");
                String filename = sanitizeFilename(params.get("filename"));
                String password = params.get("password");
                
                if (contentB64 == null || filename == null || password == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing required fields: content, filename, password\"}");
                    return;
                }
                
                if (password.length() < 4) {
                    sendJson(exchange, 400, "{\"error\":\"Password must be at least 4 characters\"}");
                    return;
                }
                
                byte[] content = Base64.getDecoder().decode(contentB64);
                if (content.length > MAX_FILE_SIZE) {
                    sendJson(exchange, 400, "{\"error\":\"File too large (max 10MB)\"}");
                    return;
                }

                String obfuscated = Obfusor.encryptBytesToObfuscatedStringPublic(content, password);
                byte[] encrypted = obfuscated.getBytes(StandardCharsets.UTF_8);
                String encryptedB64 = Base64.getEncoder().encodeToString(encrypted);

                sendJson(exchange, 200, String.format(
                    "{\"status\":\"success\",\"result\":\"%s\",\"filename\":\"%s.obf\"}",
                    encryptedB64, escapeJson(filename)
                ));
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Decrypt and execute endpoint
    private static class DecryptExecHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String body = readBody(exchange);
                Map<String, String> params = parseJson(body);
                
                String encryptedB64 = params.get("encryptedData");
                String password = params.get("password");
                
                if (encryptedB64 == null || password == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing required fields: encryptedData, password\"}");
                    return;
                }
                
                byte[] encrypted = Base64.getDecoder().decode(encryptedB64);
                if (encrypted.length > MAX_FILE_SIZE) {
                    sendJson(exchange, 400, "{\"error\":\"File too large (max 10MB)\"}");
                    return;
                }

                String obf = new String(encrypted, StandardCharsets.UTF_8);
                String code = Obfusor.decryptObfuscatedStringToSource(obf, password);
                String output = Obfusor.executeSourceWithOutput(code);

                sendJson(exchange, 200, String.format(
                    "{\"status\":\"success\",\"output\":\"%s\"}",
                    escapeJson(output)
                ));
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Simple static file handler (serves index.html)
    private static class StaticFileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            if ("/".equals(path)) path = "/index.html";
            
            try {
                Path filePath = Paths.get("." + path);
                if (!Files.exists(filePath) || Files.isDirectory(filePath)) {
                    sendJson(exchange, 404, "{\"error\":\"File not found\"}");
                    return;
                }
                
                byte[] content = Files.readAllBytes(filePath);
                String contentType = getContentType(path);
                
                Headers headers = exchange.getResponseHeaders();
                headers.set("Content-Type", contentType);
                addCors(exchange);
                
                exchange.sendResponseHeaders(200, content.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(content);
                }
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"Server error\"}");
            }
        }
        
        private String getContentType(String path) {
            if (path.endsWith(".html")) return "text/html; charset=utf-8";
            if (path.endsWith(".css")) return "text/css";
            if (path.endsWith(".js")) return "application/javascript";
            if (path.endsWith(".json")) return "application/json";
            return "application/octet-stream";
        }
    }
    
    // Interactive decrypt and execute endpoint
    private static class DecryptExecInteractiveHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String body = readBody(exchange);
                Map<String, String> params = parseJson(body);
                
                String encryptedB64 = params.get("encryptedData");
                String password = params.get("password");
                String mode = params.get("mode");
                
                if (encryptedB64 == null || password == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing required fields: encryptedData, password\"}");
                    return;
                }
                
                byte[] encrypted = Base64.getDecoder().decode(encryptedB64);
                if (encrypted.length > MAX_FILE_SIZE) {
                    sendJson(exchange, 400, "{\"error\":\"File too large (max 10MB)\"}");
                    return;
                }
                
                // Decrypt directly from bytes (no temp file)
                String code = decryptToCodeStringFromBytes(encrypted, password);
                
                // Start interactive execution based on requested mode
                String sessionId = UUID.randomUUID().toString();
                boolean terminalMode = true;
                String result;
                if ("web".equalsIgnoreCase(mode)) {
                    try {
                        result = Obfusor.startInteractiveExecutionInProcess(code, sessionId);
                        terminalMode = false;
                    } catch (UnsupportedOperationException e) {
                        // Fallback to terminal mode if in-process not supported
                        result = Obfusor.startInteractiveExecution(code, sessionId);
                        terminalMode = true;
                    }
                } else {
                    result = Obfusor.startInteractiveExecution(code, sessionId);
                    terminalMode = true;
                }
                
                sendJson(exchange, 200, String.format(
                    "{\"status\":\"success\",\"sessionId\":\"%s\",\"message\":\"%s\",\"terminalMode\":%s}",
                    sessionId, escapeJson(result), terminalMode ? "true" : "false"
                ));
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Send input to interactive process
    private static class ProcessInputHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String body = readBody(exchange);
                Map<String, String> params = parseJson(body);
                
                String sessionId = params.get("sessionId");
                String input = params.get("input");
                
                if (sessionId == null || input == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing required fields: sessionId, input\"}");
                    return;
                }
                
                Obfusor.sendInputToProcess(sessionId, input);
                sendJson(exchange, 200, "{\"status\":\"success\",\"message\":\"Input sent\"}");
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Get output from interactive process
    private static class ProcessOutputHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String query = exchange.getRequestURI().getQuery();
                String sessionId = null;
                if (query != null) {
                    for (String param : query.split("&")) {
                        String[] parts = param.split("=");
                        if (parts.length == 2 && "sessionId".equals(parts[0])) {
                            sessionId = java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                            break;
                        }
                    }
                }
                
                if (sessionId == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing sessionId parameter\"}");
                    return;
                }
                
                String output = Obfusor.getProcessOutput(sessionId);
                sendJson(exchange, 200, String.format(
                    "{\"status\":\"success\",\"output\":\"%s\"}", escapeJson(output)
                ));
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Check process status
    private static class ProcessStatusHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            try {
                String query = exchange.getRequestURI().getQuery();
                String sessionId = null;
                if (query != null) {
                    for (String param : query.split("&")) {
                        String[] parts = param.split("=");
                        if (parts.length == 2 && "sessionId".equals(parts[0])) {
                            sessionId = java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                            break;
                        }
                    }
                }
                
                if (sessionId == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing sessionId parameter\"}");
                    return;
                }
                
                boolean alive = Obfusor.isProcessAlive(sessionId);
                sendJson(exchange, 200, String.format(
                    "{\"status\":\"success\",\"alive\":%s}", alive
                ));
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Stop interactive process
    private static class ProcessStopHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                addCors(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            addCors(exchange);
            
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            
            if (!validateToken(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Invalid or missing API token\"}");
                return;
            }
            
            try {
                String body = readBody(exchange);
                Map<String, String> params = parseJson(body);
                
                String sessionId = params.get("sessionId");
                if (sessionId == null) {
                    sendJson(exchange, 400, "{\"error\":\"Missing sessionId\"}");
                    return;
                }
                
                Obfusor.stopProcess(sessionId);
                Obfusor.cleanupTerminalSession(sessionId);
                sendJson(exchange, 200, "{\"status\":\"success\",\"message\":\"Process stopped\"}");
                
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        }
    }
    
    // Simple JSON parser (for basic key-value pairs)
    private static Map<String, String> parseJson(String json) {
        Map<String, String> map = new HashMap<>();
        Pattern pattern = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]+)\"");
        java.util.regex.Matcher matcher = pattern.matcher(json);
        while (matcher.find()) {
            map.put(matcher.group(1), matcher.group(2));
        }
        return map;
    }
    
    // Helper method to decrypt and get source code string from bytes (no temp file)
    private static String decryptToCodeStringFromBytes(byte[] encryptedBytes, String password) throws Exception {
        String obf = new String(encryptedBytes, StandardCharsets.UTF_8);
        return Obfusor.decryptObfuscatedStringToSource(obf, password);
    }
    
    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}

