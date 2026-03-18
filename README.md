# OBFUSOR - Secure Code Distribution Engine

A modern, responsive web application for encrypting, decrypting, and executing Java/Python code securely across a local network.

## Features

- 🔐 **Secure Encryption**: AES-256-GCM encryption with PBKDF2 key derivation
- 🌐 **Multi-Device Support**: Works on mobile, tablet, and desktop
- 🎨 **Modern UI**: Dark mode theme with terminal-like output console
- 🔒 **Token-Based Security**: API token validation for backend access
- 📡 **LAN Deployment**: Accessible across local network (0.0.0.0 binding)
- ⚡ **Real-Time Execution**: Execute decrypted code and view output in browser

## Project Structure

```
OBFUSOR/
├── Obfusor.java              # Core encryption/decryption engine
├── ObfusorHttpServer.java    # HTTP REST API server
├── index.html                # Frontend web application
└── README.md                 # This file
```

## Prerequisites

- **Java JDK 8+** (not JRE - JDK required for compilation)
- **Python 3.x** (if executing Python code)
- Modern web browser (Chrome, Firefox, Edge, Safari)

## Quick Start

### 1. Compile the Backend

```bash
cd OBFUSOR
javac Obfusor.java ObfusorHttpServer.java
```

### 2. Start the HTTP Server

```bash
java ObfusorHttpServer 8080
```

You should see:
```
╔════════════════════════════════════════════════════════╗
║     OBFUSOR HTTP SERVER - REST API ENGINE             ║
╚════════════════════════════════════════════════════════╝
Server running on:
  Local:  http://localhost:8080
  LAN:    http://192.168.1.10:8080
  Token:  abc123def456...
```

**Note the API token** - you'll need it (though the frontend auto-fetches it).

### 3. Open the Frontend

**Option A: Via HTTP Server (Recommended)**
- The server automatically serves `index.html` at `http://localhost:8080/`
- Open your browser and navigate to: `http://localhost:8080/`

**Option B: Direct File**
- Open `index.html` directly in your browser
- Enter the backend URL manually (e.g., `http://192.168.1.10:8080`)

### 4. Connect from Other Devices

1. Find your server's IP address (shown in server startup message)
2. On another device (phone, tablet, another PC):
   - Open `index.html` in a browser
   - Enter the server IP: `http://YOUR_IP:8080`
   - Click "Connect" or "Auto Detect"

## API Endpoints

### `GET /api/health`
Health check endpoint.

**Response:**
```json
{"status":"ok","service":"Obfusor API"}
```

### `GET /api/token`
Get current API token.

**Response:**
```json
{"token":"abc123def456..."}
```

### `POST /api/encrypt`
Encrypt a source file.

**Headers:**
- `Content-Type: application/json`
- `X-API-Token: <token>`

**Body:**
```json
{
  "content": "<base64-encoded-file-content>",
  "filename": "Calculator.java",
  "password": "your-password"
}
```

**Response:**
```json
{
  "status": "success",
  "result": "<base64-encoded-encrypted-file>",
  "filename": "Calculator.java.obf"
}
```

### `POST /api/decrypt-exec`
Decrypt and execute an encrypted file.

**Headers:**
- `Content-Type: application/json`
- `X-API-Token: <token>`

**Body:**
```json
{
  "encryptedData": "<base64-encoded-encrypted-file>",
  "password": "your-password"
}
```

**Response:**
```json
{
  "status": "success",
  "output": "Program output here..."
}
```

## Security Features

1. **Token-Based Authentication**: All API requests require a valid token
2. **Input Validation**: File size limits (10MB), filename sanitization
3. **Password Requirements**: Minimum 4 characters
4. **CORS Support**: Configured for cross-origin requests
5. **Secure Encryption**: AES-256-GCM with authenticated encryption

## Usage Examples

### Encrypting a Java File

1. Go to **Encrypt** tab
2. Click to select `Calculator.java`
3. Enter a password (min 4 characters)
4. Click **Encrypt & Download**
5. Download `Calculator.java.obf`

### Decrypting and Executing

1. Go to **Decrypt & Execute** tab
2. Click to select `Calculator.java.obf`
3. Enter the same password
4. Click **Decrypt & Execute**
5. View output in the **Execution Console**

## Troubleshooting

### Backend won't start
- Ensure port 8080 is not in use: `netstat -an | findstr 8080`
- Check Java version: `java -version` (should be JDK, not JRE)
- Try a different port: `java ObfusorHttpServer 8081`

### Frontend can't connect
- Verify backend is running and shows "Server running on..."
- Check firewall settings (allow port 8080)
- Ensure both devices are on the same network
- Try `http://localhost:8080` first, then try LAN IP

### Execution fails
- Ensure `javac` and `java` are in PATH (for Java files)
- Ensure `python` is in PATH (for Python files)
- Check console output for specific error messages

### File upload issues
- Maximum file size: 10MB
- Supported formats: `.java`, `.py` for encryption; `.obf` for decryption

## Network Configuration

### Finding Your IP Address

**Windows:**
```bash
ipconfig
# Look for "IPv4 Address" under your network adapter
```

**Linux/Mac:**
```bash
ifconfig
# or
ip addr show
```

### Firewall Rules

**Windows Firewall:**
1. Open Windows Defender Firewall
2. Advanced Settings → Inbound Rules → New Rule
3. Port → TCP → 8080 → Allow

**Linux (iptables):**
```bash
sudo iptables -A INPUT -p tcp --dport 8080 -j ACCEPT
```

## Development

### Modifying the Backend

- Edit `Obfusor.java` for core encryption logic
- Edit `ObfusorHttpServer.java` for API endpoints
- Recompile: `javac Obfusor.java ObfusorHttpServer.java`

### Modifying the Frontend

- Edit `index.html` (all CSS/JS is inline)
- No build process required - just refresh browser

## License

This project is provided as-is for educational and development purposes.

## Support

For issues or questions:
1. Check the Troubleshooting section
2. Review console/terminal output for error messages
3. Ensure all prerequisites are installed correctly

---

**Built with ❤️ using Java and modern web technologies**

