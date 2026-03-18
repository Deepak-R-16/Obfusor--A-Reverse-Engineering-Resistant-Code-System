import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.KeySpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.tools.*;

public class Obfusor {

    private static final int ITERATIONS = 100000;
    private static final int KEY_SIZE = 256;
    
    // Interactive process management
    private static final Map<String, ProcessSession> activeProcesses = new ConcurrentHashMap<>();

    // Simple ANSI styling for a richer terminal UI
    private static final String RESET  = "\u001B[0m";
    private static final String BOLD   = "\u001B[1m";
    private static final String CYAN   = "\u001B[36m";
    private static final String GREEN  = "\u001B[32m";
    private static final String RED    = "\u001B[31m";
    private static final String YELLOW = "\u001B[33m";
    private static final String GRAY   = "\u001B[90m";

    /* ================= OBFUSCATION ================= */
    private static String obfuscate(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) sb.append((char)(c + 5));
        return sb.toString();
    }

    private static String unobfuscate(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) sb.append((char)(c - 5));
        return sb.toString();
    }
    
    // Public access for HTTP server
    public static String unobfuscatePublic(String s) {
        return unobfuscate(s);
    }

    /* ================= KEY DERIVATION ================= */
    private static SecretKey deriveKey(String password, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_SIZE);
        return new SecretKeySpec(factory.generateSecret(spec).getEncoded(), "AES");
    }
    
    // Public access for HTTP server
    public static SecretKey deriveKeyPublic(String password, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_SIZE);
        return new SecretKeySpec(factory.generateSecret(spec).getEncoded(), "AES");
    }

    /* ================= ENCRYPT ================= */
    public static void encryptFile(String file, String password) throws Exception {
        byte[] data = Files.readAllBytes(Paths.get(file));
        String obfuscated = encryptBytesToObfuscatedString(data, password);
        Files.write(Paths.get(file + ".obf"), obfuscated.getBytes());
        System.out.println("[+] Obfusor encrypted → " + file + ".obf");
    }

    // Core encrypt helper (in-memory, no temp files)
    private static String encryptBytesToObfuscatedString(byte[] data, String password) throws Exception {
        byte[] salt = new byte[16];
        SecureRandom.getInstanceStrong().nextBytes(salt);

        SecretKey key = deriveKey(password, salt);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gzip = new GZIPOutputStream(bos);
        gzip.write(data);
        gzip.close();
        byte[] compressed = bos.toByteArray();

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(compressed);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(salt);
        out.write(iv);
        out.write(encrypted);

        String encoded = Base64.getEncoder().encodeToString(out.toByteArray());
        return obfuscate(encoded);
    }

    // Public helper for HTTP server (in-memory encryption)
    public static String encryptBytesToObfuscatedStringPublic(byte[] data, String password) throws Exception {
        return encryptBytesToObfuscatedString(data, password);
    }

    /* ================= DECRYPT & EXECUTE ================= */
    public static void decryptAndExecute(String encFile, String password) throws Exception {
        String obf = new String(Files.readAllBytes(Paths.get(encFile)));
        String source = decryptObfuscatedStringToSource(obf, password);
        executeSource(source);
    }

    // Helper for CLI to decrypt and then open terminal for execution when possible
    public static void decryptAndExecuteInTerminal(String encFile, String password) throws Exception {
        String obf = new String(Files.readAllBytes(Paths.get(encFile)));
        String source = decryptObfuscatedStringToSource(obf, password);
        try {
            String sessionId = UUID.randomUUID().toString();
            String message = startInteractiveExecution(source, sessionId);
            System.out.println(message);
        } catch (UnsupportedOperationException e) {
            String output = executeSourceWithOutput(source);
            System.out.print(output);
        }
    }

    /* ================= DECRYPT & EXECUTE WITH OUTPUT (for API) ================= */
    public static String decryptAndExecuteWithOutput(String encFile, String password) throws Exception {
        String obf = new String(Files.readAllBytes(Paths.get(encFile)));
        String source = decryptObfuscatedStringToSource(obf, password);
        return executeSourceWithOutput(source);
    }

    // Core decrypt helper (in-memory, shared by CLI and HTTP)
    private static byte[] decryptObfuscatedStringToSourceBytes(String obf, String password) throws Exception {
        byte[] decoded = Base64.getDecoder().decode(unobfuscate(obf));

        if (decoded.length < 28) {
            throw new IllegalArgumentException("Invalid encrypted file format");
        }

        int offset = 0;
        byte[] salt = Arrays.copyOfRange(decoded, offset, offset += 16);
        byte[] iv = Arrays.copyOfRange(decoded, offset, offset += 12);
        byte[] cipherText = Arrays.copyOfRange(decoded, offset, decoded.length);

        SecretKey key = deriveKey(password, salt);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] decompressed = cipher.doFinal(cipherText);

        GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(decompressed));
        byte[] source = gis.readAllBytes();
        return source;
    }

    public static String decryptObfuscatedStringToSource(String obf, String password) throws Exception {
        byte[] source = decryptObfuscatedStringToSourceBytes(obf, password);
        return new String(source);
    }

    /* ================= EXECUTION ================= */
    private static void executeSource(String code) throws Exception {
        // For terminal UI, use in-memory execution
        String output = executeSourceWithOutput(code);
        System.out.print(output);
    }

    /* ================= EXECUTION WITH OUTPUT CAPTURE (for API) ================= */
    public static String executeSourceWithOutput(String code) throws Exception {
        // Try to detect Java class name from source
        String detectedJavaClass = null;
        {
            java.util.regex.Matcher mPub = java.util.regex.Pattern.compile("\\bpublic\\s+class\\s+(\\w+)").matcher(code);
            if (mPub.find()) detectedJavaClass = mPub.group(1);
            if (detectedJavaClass == null) {
                java.util.regex.Matcher mCls = java.util.regex.Pattern.compile("\\bclass\\s+(\\w+)").matcher(code);
                if (mCls.find()) detectedJavaClass = mCls.group(1);
            }
        }

        // Java detection - use in-memory compilation (NO TEMP FILES)
        if (code.contains("class ")) {
            return executeJavaInMemory(code, detectedJavaClass);
        }
        // Python detection - still needs temp file for now (Python doesn't have in-memory execution)
        else if (code.contains("def ") || code.contains("import ")) {
            Process run = new ProcessBuilder("python", "-c", code).start();
            String runOutput = readProcessOutput(run);
            run.waitFor();
            return runOutput.isEmpty() ? "(No output)" : runOutput;
        } else {
            return "Unsupported language";
        }
    }

    /* ================= IN-MEMORY JAVA EXECUTION (NO TEMP FILES) ================= */
    private static String executeJavaInMemory(String code, String detectedClassName) throws Exception {
        String className = detectedClassName;
        if (className == null) {
            className = "DecryptedMain";
        }

        // Use JavaCompiler API for in-memory compilation
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return "Error: JavaCompiler not available. JDK required (not JRE).";
        }

        // Create in-memory source file
        JavaFileObject source = new SimpleJavaFileObject(
            URI.create("string:///" + className + ".java"),
            JavaFileObject.Kind.SOURCE
        ) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };

        // Create in-memory file manager
        StandardJavaFileManager stdManager = compiler.getStandardFileManager(null, null, null);
        InMemoryFileManager memManager = new InMemoryFileManager(stdManager);

        JavaCompiler.CompilationTask task = compiler.getTask(
            null, memManager, null, null, null, Collections.singletonList(source)
        );

        boolean success = task.call();
        if (!success) {
            return "Compilation Error: Check code syntax.";
        }

        // Get compiled class bytes from memory
        byte[] classBytes = memManager.getClassBytes(className);
        if (classBytes == null) {
            return "Error: Class file not found after compilation.";
        }

        // Load and execute from memory using custom class loader
        InMemoryClassLoader classLoader = new InMemoryClassLoader();
        classLoader.addClass(className, classBytes);
        Class<?> clazz = classLoader.loadClass(className);

        // Capture output by redirecting System.out
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        
        System.setOut(new PrintStream(baos, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(baos, true, StandardCharsets.UTF_8));

        try {
            // Find main method and invoke it
            java.lang.reflect.Method mainMethod = clazz.getMethod("main", String[].class);
            mainMethod.invoke(null, (Object) new String[0]);
        } catch (NoSuchMethodException e) {
            return "Error: No main(String[] args) method found in " + className;
        } catch (Exception e) {
            return "Execution Error: " + e.getMessage();
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }

        String output = baos.toString(StandardCharsets.UTF_8.name());
        return output.isEmpty() ? "(No output)" : output.trim();
    }

    /* ================= IN-MEMORY FILE MANAGER ================= */
    static class InMemoryFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        private final Map<String, byte[]> classBytes = new HashMap<>();

        InMemoryFileManager(StandardJavaFileManager fileManager) {
            super(fileManager);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(
            Location location, String className, JavaFileObject.Kind kind, FileObject sibling) {
            if (kind == JavaFileObject.Kind.CLASS) {
                return new SimpleJavaFileObject(
                    URI.create("mem:///" + className.replace('.', '/') + ".class"), kind
                ) {
                    @Override
                    public OutputStream openOutputStream() {
                        return new ByteArrayOutputStream() {
                            @Override
                            public void close() throws IOException {
                                classBytes.put(className, toByteArray());
                                super.close();
                            }
                        };
                    }
                };
            }
            try {
                return super.getJavaFileForOutput(location, className, kind, sibling);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        byte[] getClassBytes(String className) {
            return classBytes.get(className);
        }
    }

    /* ================= IN-MEMORY CLASS LOADER ================= */
    static class InMemoryClassLoader extends ClassLoader {
        private final Map<String, byte[]> classes = new HashMap<>();

        void addClass(String name, byte[] classBytes) {
            classes.put(name, classBytes);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] classBytes = classes.get(name);
            if (classBytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, classBytes, 0, classBytes.length);
        }
    }

    /* ================= INTERACTIVE EXECUTION (for API with user input) ================= */
    public static String startInteractiveExecution(String code, String sessionId) throws Exception {
        String detectedJavaClass = null;
        {
            java.util.regex.Matcher mPub = java.util.regex.Pattern.compile("\\bpublic\\s+class\\s+(\\w+)").matcher(code);
            if (mPub.find()) detectedJavaClass = mPub.group(1);
            if (detectedJavaClass == null) {
                java.util.regex.Matcher mCls = java.util.regex.Pattern.compile("\\bclass\\s+(\\w+)").matcher(code);
                if (mCls.find()) detectedJavaClass = mCls.group(1);
            }
        }

        if (code.contains("class ")) {
            return startInteractiveJavaExecutionInTerminal(code, detectedJavaClass, sessionId);
        } else if (code.contains("def ") || code.contains("import ")) {
            return startInteractivePythonExecutionInTerminal(code, sessionId);
        } else {
            throw new UnsupportedOperationException("Interactive execution currently only supports Java and Python");
        }
    }
    
    public static String startInteractiveExecutionInProcess(String code, String sessionId) throws Exception {
        String detectedJavaClass = null;
        {
            java.util.regex.Matcher mPub = java.util.regex.Pattern.compile("\\bpublic\\s+class\\s+(\\w+)").matcher(code);
            if (mPub.find()) detectedJavaClass = mPub.group(1);
            if (detectedJavaClass == null) {
                java.util.regex.Matcher mCls = java.util.regex.Pattern.compile("\\bclass\\s+(\\w+)").matcher(code);
                if (mCls.find()) detectedJavaClass = mCls.group(1);
            }
        }
        if (code.contains("class ")) {
            return startInteractiveJavaExecution(code, detectedJavaClass, sessionId);
        } else if (code.contains("def ") || code.contains("import ")) {
            return startInteractivePythonExecutionInProcess(code, sessionId);
        } else {
            throw new UnsupportedOperationException("Interactive execution currently only supports Java and Python");
        }
    }
    
    /* ================= INTERACTIVE EXECUTION IN TERMINAL WINDOW ================= */
    private static String startInteractiveJavaExecutionInTerminal(String code, String detectedClassName, String sessionId) throws Exception {
        String className = detectedClassName != null ? detectedClassName : "DecryptedMain";

        // Compile in memory
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new RuntimeException("JavaCompiler not available. JDK required.");
        }

        JavaFileObject source = new SimpleJavaFileObject(
            URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE
        ) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };

        StandardJavaFileManager stdManager = compiler.getStandardFileManager(null, null, null);
        InMemoryFileManager memManager = new InMemoryFileManager(stdManager);

        JavaCompiler.CompilationTask task = compiler.getTask(
            null, memManager, null, null, null, Collections.singletonList(source)
        );

        if (!task.call()) {
            throw new RuntimeException("Compilation failed");
        }

        byte[] classBytes = memManager.getClassBytes(className);
        if (classBytes == null) {
            throw new RuntimeException("Class bytes not found");
        }

        // Write class to temp directory (needed for ProcessBuilder to run in terminal)
        File tempDir = Files.createTempDirectory("obfusor_terminal_").toFile();
        tempDir.deleteOnExit();
        File classFile = new File(tempDir, className + ".class");
        Files.write(classFile.toPath(), classBytes);

        // Open terminal window and run the program
        String os = System.getProperty("os.name").toLowerCase();
        ProcessBuilder pb;
        
        if (os.contains("win")) {
            // Windows: Open new cmd window
            String javaCmd = String.format("java -cp \"%s\" %s", tempDir.getAbsolutePath(), className);
            pb = new ProcessBuilder("cmd", "/c", "start", "\"OBFUSOR - " + className + "\"", "cmd", "/k", javaCmd);
        } else if (os.contains("mac")) {
            // macOS: Open new Terminal window
            String javaCmd = String.format("cd '%s' && java -cp '%s' %s", tempDir.getAbsolutePath(), tempDir.getAbsolutePath(), className);
            pb = new ProcessBuilder("osascript", "-e", 
                String.format("tell application \"Terminal\" to do script \"%s\"", javaCmd));
        } else {
            // Linux: Open new xterm/gnome-terminal
            String javaCmd = String.format("cd '%s' && java -cp '%s' %s; echo 'Press Enter to close...'; read", 
                tempDir.getAbsolutePath(), tempDir.getAbsolutePath(), className);
            if (new File("/usr/bin/gnome-terminal").exists()) {
                pb = new ProcessBuilder("gnome-terminal", "--", "bash", "-c", javaCmd);
            } else if (new File("/usr/bin/xterm").exists()) {
                pb = new ProcessBuilder("xterm", "-e", "bash", "-c", javaCmd);
            } else {
                // Fallback: try x-terminal-emulator
                pb = new ProcessBuilder("x-terminal-emulator", "-e", "bash", "-c", javaCmd);
            }
        }

        pb.start();
        
        // Store session info for cleanup later
        TerminalSession session = new TerminalSession(sessionId, tempDir);
        terminalSessions.put(sessionId, session);

        return "Terminal window opened with session ID: " + sessionId;
    }
    
    private static String startInteractivePythonExecutionInTerminal(String code, String sessionId) throws Exception {
        File tempDir = Files.createTempDirectory("obfusor_py_terminal_").toFile();
        tempDir.deleteOnExit();
        File scriptFile = new File(tempDir, "script.py");
        Files.write(scriptFile.toPath(), code.getBytes(StandardCharsets.UTF_8));

        String os = System.getProperty("os.name").toLowerCase();
        ProcessBuilder pb;

        if (os.contains("win")) {
            String pyCmd = String.format("python \"%s\"", scriptFile.getAbsolutePath());
            pb = new ProcessBuilder("cmd", "/c", "start", "\"OBFUSOR - Python\"", "cmd", "/k", pyCmd);
        } else if (os.contains("mac")) {
            String pyCmd = String.format("cd '%s' && python '%s'", tempDir.getAbsolutePath(), scriptFile.getName());
            pb = new ProcessBuilder("osascript", "-e",
                String.format("tell application \"Terminal\" to do script \"%s\"", pyCmd));
        } else {
            String pyCmd = String.format("cd '%s' && python '%s'; echo 'Press Enter to close...'; read",
                tempDir.getAbsolutePath(), scriptFile.getName());
            if (new File("/usr/bin/gnome-terminal").exists()) {
                pb = new ProcessBuilder("gnome-terminal", "--", "bash", "-c", pyCmd);
            } else if (new File("/usr/bin/xterm").exists()) {
                pb = new ProcessBuilder("xterm", "-e", "bash", "-c", pyCmd);
            } else {
                pb = new ProcessBuilder("x-terminal-emulator", "-e", "bash", "-c", pyCmd);
            }
        }

        pb.start();

        TerminalSession session = new TerminalSession(sessionId, tempDir);
        terminalSessions.put(sessionId, session);

        return "Terminal window opened with session ID: " + sessionId;
    }
    
    // Terminal session tracking
    private static final Map<String, TerminalSession> terminalSessions = new ConcurrentHashMap<>();
    
    static class TerminalSession {
        final String sessionId;
        final File tempDir;
        
        TerminalSession(String sessionId, File tempDir) {
            this.sessionId = sessionId;
            this.tempDir = tempDir;
        }
    }
    
    public static void cleanupTerminalSession(String sessionId) {
        TerminalSession session = terminalSessions.remove(sessionId);
        if (session != null && session.tempDir.exists()) {
            // Cleanup temp directory (files will be deleted when JVM exits due to deleteOnExit)
            try {
                Files.walk(session.tempDir.toPath())
                    .sorted(Comparator.reverseOrder())
                    .forEach(path -> {
                        try { Files.delete(path); } catch (IOException ignored) {}
                    });
            } catch (IOException ignored) {}
        }
    }

    private static String startInteractiveJavaExecution(String code, String detectedClassName, String sessionId) throws Exception {
        String className = detectedClassName != null ? detectedClassName : "DecryptedMain";

        // Compile in memory
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new RuntimeException("JavaCompiler not available. JDK required.");
        }

        JavaFileObject source = new SimpleJavaFileObject(
            URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE
        ) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };

        StandardJavaFileManager stdManager = compiler.getStandardFileManager(null, null, null);
        InMemoryFileManager memManager = new InMemoryFileManager(stdManager);

        JavaCompiler.CompilationTask task = compiler.getTask(
            null, memManager, null, null, null, Collections.singletonList(source)
        );

        if (!task.call()) {
            throw new RuntimeException("Compilation failed");
        }

        byte[] classBytes = memManager.getClassBytes(className);
        if (classBytes == null) {
            throw new RuntimeException("Class bytes not found");
        }

        // Create process with IO streams
        InMemoryClassLoader loader = new InMemoryClassLoader();
        loader.addClass(className, classBytes);
        Class<?> clazz = loader.loadClass(className);

        // Start process in separate thread with IO redirection
        InteractiveProcess proc = new InteractiveProcess(clazz, className);
        activeProcesses.put(sessionId, proc);
        proc.start();

        return "Process started with session ID: " + sessionId;
    }

    public static String sendInputToProcess(String sessionId, String input) throws Exception {
        ProcessSession proc = activeProcesses.get(sessionId);
        if (proc == null) {
            throw new IllegalArgumentException("Process session not found: " + sessionId);
        }
        proc.sendInput(input);
        return "Input sent";
    }

    public static String getProcessOutput(String sessionId) {
        ProcessSession proc = activeProcesses.get(sessionId);
        if (proc == null) {
            return "";
        }
        return proc.getOutput();
    }

    public static boolean isProcessAlive(String sessionId) {
        ProcessSession proc = activeProcesses.get(sessionId);
        return proc != null && proc.isAlive();
    }

    public static void stopProcess(String sessionId) {
        ProcessSession proc = activeProcesses.remove(sessionId);
        if (proc != null) {
            proc.stop();
        }
    }

    /* ================= INTERACTIVE PROCESS WRAPPER ================= */
    interface ProcessSession {
        void start();
        void sendInput(String input);
        String getOutput();
        boolean isAlive();
        void stop();
    }

    static class InteractiveProcess implements ProcessSession {
        private final Class<?> clazz;
        private final String className;
        private final BlockingQueue<String> inputQueue = new LinkedBlockingQueue<>();
        private final StringBuilder outputBuffer = new StringBuilder();
        private Thread executionThread;
        private volatile boolean running = false;
        private PipedInputStream processInput;
        private PipedOutputStream processOutput;
        private PrintStream originalOut, originalErr;
        private InputStream originalIn;

        InteractiveProcess(Class<?> clazz, String className) {
            this.clazz = clazz;
            this.className = className;
        }

        public void start() {
            running = true;
            executionThread = new Thread(() -> {
                try {
                    // Redirect System.in, System.out, System.err
                    originalIn = System.in;
                    originalOut = System.out;
                    originalErr = System.err;

                    PipedOutputStream inputPipe = new PipedOutputStream();
                    processInput = new PipedInputStream(inputPipe);
                    System.setIn(processInput);

                    PipedInputStream outputPipe = new PipedInputStream();
                    processOutput = new PipedOutputStream(outputPipe);
                    System.setOut(new PrintStream(processOutput, true, StandardCharsets.UTF_8));
                    System.setErr(new PrintStream(processOutput, true, StandardCharsets.UTF_8));

                    // Start input reader thread
                    Thread inputThread = new Thread(() -> {
                        try {
                            while (running) {
                                String input = inputQueue.poll(100, TimeUnit.MILLISECONDS);
                                if (input != null) {
                                    inputPipe.write((input + "\n").getBytes(StandardCharsets.UTF_8));
                                    inputPipe.flush();
                                }
                            }
                        } catch (Exception e) {
                            // Ignore
                        }
                    });
                    inputThread.setDaemon(true);
                    inputThread.start();

                    // Start output reader thread
                    Thread outputThread = new Thread(() -> {
                        try {
                            byte[] buffer = new byte[1024];
                            int read;
                            while (running && (read = outputPipe.read(buffer)) != -1) {
                                String text = new String(buffer, 0, read, StandardCharsets.UTF_8);
                                synchronized (outputBuffer) {
                                    outputBuffer.append(text);
                                }
                            }
                        } catch (Exception e) {
                            // Ignore
                        }
                    });
                    outputThread.setDaemon(true);
                    outputThread.start();

                    // Execute main method
                    java.lang.reflect.Method mainMethod = clazz.getMethod("main", String[].class);
                    mainMethod.invoke(null, (Object) new String[0]);

                } catch (Exception e) {
                    synchronized (outputBuffer) {
                        outputBuffer.append("Error: ").append(e.getMessage()).append("\n");
                    }
                } finally {
                    running = false;
                    // Restore original streams
                    if (originalIn != null) System.setIn(originalIn);
                    if (originalOut != null) System.setOut(originalOut);
                    if (originalErr != null) System.setErr(originalErr);
                }
            });
            executionThread.setDaemon(true);
            executionThread.start();
        }

        public void sendInput(String input) {
            if (running) {
                inputQueue.offer(input);
            }
        }

        public String getOutput() {
            synchronized (outputBuffer) {
                String result = outputBuffer.toString();
                outputBuffer.setLength(0); // Clear after reading
                return result;
            }
        }

        public boolean isAlive() {
            return running && executionThread != null && executionThread.isAlive();
        }

        public void stop() {
            running = false;
            if (executionThread != null) {
                executionThread.interrupt();
            }
        }
    }

    static class ExternalProcessSession implements ProcessSession {
        private final ProcessBuilder builder;
        private Process process;
        private final BlockingQueue<String> inputQueue = new LinkedBlockingQueue<>();
        private final StringBuilder outputBuffer = new StringBuilder();
        private volatile boolean running = false;
        private Thread inputThread;
        private Thread outputThread;
        private Thread errorThread;

        ExternalProcessSession(ProcessBuilder builder) {
            this.builder = builder;
        }

        public void start() {
            try {
                process = builder.start();
                running = true;

                inputThread = new Thread(() -> {
                    try (OutputStream os = process.getOutputStream()) {
                        while (running && process.isAlive()) {
                            String input = inputQueue.poll(100, TimeUnit.MILLISECONDS);
                            if (input != null) {
                                os.write((input + "\n").getBytes(StandardCharsets.UTF_8));
                                os.flush();
                            }
                        }
                    } catch (Exception e) {
                    }
                });
                inputThread.setDaemon(true);
                inputThread.start();

                outputThread = new Thread(() -> {
                    try (InputStream is = process.getInputStream()) {
                        byte[] buf = new byte[1024];
                        int r;
                        while ((r = is.read(buf)) != -1) {
                            String text = new String(buf, 0, r, StandardCharsets.UTF_8);
                            synchronized (outputBuffer) {
                                outputBuffer.append(text);
                            }
                        }
                    } catch (Exception e) {
                    }
                });
                outputThread.setDaemon(true);
                outputThread.start();

                errorThread = new Thread(() -> {
                    try (InputStream es = process.getErrorStream()) {
                        byte[] buf = new byte[1024];
                        int r;
                        while ((r = es.read(buf)) != -1) {
                            String text = new String(buf, 0, r, StandardCharsets.UTF_8);
                            synchronized (outputBuffer) {
                                outputBuffer.append(text);
                            }
                        }
                    } catch (Exception e) {
                    }
                });
                errorThread.setDaemon(true);
                errorThread.start();
            } catch (IOException e) {
                running = false;
                synchronized (outputBuffer) {
                    outputBuffer.append("Error: ").append(e.getMessage()).append("\n");
                }
            }
        }

        public void sendInput(String input) {
            if (running) {
                inputQueue.offer(input);
            }
        }

        public String getOutput() {
            synchronized (outputBuffer) {
                String result = outputBuffer.toString();
                outputBuffer.setLength(0);
                return result;
            }
        }

        public boolean isAlive() {
            return running && process != null && process.isAlive();
        }

        public void stop() {
            running = false;
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static String startInteractivePythonExecutionInProcess(String code, String sessionId) {
        ProcessBuilder pb = new ProcessBuilder("python", "-u", "-c", code);
        ExternalProcessSession proc = new ExternalProcessSession(pb);
        activeProcesses.put(sessionId, proc);
        proc.start();
        return "Process started with session ID: " + sessionId;
    }

    private static String readProcessOutput(Process process) throws IOException {
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
             BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
            while ((line = errorReader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }
        return output.toString().trim();
    }

    /* ================= MAIN (RICH TERMINAL UI) ================= */
    public static void main(String[] args) throws Exception {
        try (Scanner sc = new Scanner(System.in)) {
            while (true) {
                clearScreen();
                printBanner();
                printMenu();

                System.out.print(GRAY + "Select option " + RESET);
                String choice = sc.nextLine().trim();

                if ("3".equals(choice)) {
                    System.out.println();
                    System.out.println(GREEN + "[✓] Goodbye." + RESET);
                    return;
                }

                if (!"1".equals(choice) && !"2".equals(choice)) {
                    System.out.println();
                    System.out.println(RED + "[!] Invalid choice. Press ENTER to retry." + RESET);
                    sc.nextLine();
                    continue;
                }

                System.out.println();
                System.out.print(YELLOW + "Password" + RESET + " (will be used for both encrypt/decrypt): ");
                String password = sc.nextLine().trim();
                if (password.isEmpty()) {
                    System.out.println(RED + "[!] Password cannot be empty. Press ENTER to retry." + RESET);
                    sc.nextLine();
                    continue;
                }

                try {
                    if ("1".equals(choice)) {
                        System.out.println();
                        System.out.print(CYAN + "Path of source file to encrypt (.java / .py): " + RESET);
                        String path = sc.nextLine().trim();
                        if (path.isEmpty() || !Files.exists(Paths.get(path))) {
                            System.out.println(RED + "[!] File not found. Press ENTER to return to menu." + RESET);
                            sc.nextLine();
                            continue;
                        }

                        System.out.println();
                        System.out.println(GRAY + "Encrypting " + path + " ..." + RESET);
                        encryptFile(path, password);
                        System.out.println(GREEN + "[✓] Encrypted container created." + RESET);
                        System.out.println(GRAY + "   → " + path + ".enc" + RESET);
                    } else {
                        System.out.println();
                        System.out.print(CYAN + "Path of encrypted file to decrypt & execute (.obf): " + RESET);
                        String path = sc.nextLine().trim();
                        if (path.isEmpty() || !Files.exists(Paths.get(path))) {
                            System.out.println(RED + "[!] Encrypted file not found. Press ENTER to return to menu." + RESET);
                            sc.nextLine();
                            continue;
                        }

                        System.out.println();
                        System.out.println(GRAY + "Decrypting and executing " + path + " ..." + RESET);
                        decryptAndExecuteInTerminal(path, password);
                        System.out.println();
                        System.out.println(GREEN + "[✓] Execution launched. If the program opened in a terminal, use that window." + RESET);
                    }
                } catch (Exception e) {
                    System.out.println();
                    System.out.println(RED + "[!] Operation failed: " + (e.getMessage() == null ? e.toString() : e.getMessage()) + RESET);
                }

                System.out.println();
                System.out.print(GRAY + "Press ENTER to return to menu..." + RESET);
                sc.nextLine();
            }
        }
    }

    private static void clearScreen() {
        try {
            System.out.print("\u001B[H\u001B[2J");
            System.out.flush();
        } catch (Exception ignored) {
        }
    }

    private static void printBanner() {
        System.out.println(BOLD + CYAN + "┏━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┓" + RESET);
        System.out.println(BOLD + CYAN + "┃           O B F U S O R   E N G I N E       ┃" + RESET);
        System.out.println(BOLD + CYAN + "┗━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┛" + RESET);
        System.out.println(GRAY + "Local-only secure encryption & execution shell" + RESET);
        System.out.println();
    }

    private static void printMenu() {
        System.out.println(BOLD + "Main Menu" + RESET);
        System.out.println("  " + CYAN + "1" + RESET + "  Encrypt source file → .obf");
        System.out.println("  " + CYAN + "2" + RESET + "  Decrypt & execute encrypted file");
        System.out.println("  " + CYAN + "3" + RESET + "  Exit");
        System.out.println();
    }
}
