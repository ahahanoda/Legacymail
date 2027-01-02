package io.github.ahahanoda.legacymail.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** A line oriented TCP connection which can be upgraded to TLS 1.2. */
public class Connection {
    private static final int CONNECT_TIMEOUT = 30000;
    private static final int READ_TIMEOUT = 90000;
    private static final int MAX_LINE = 65536;

    private volatile Socket socket;
    private volatile boolean aborted;
    private Tls tls;
    protected InputStream in;
    protected OutputStream out;

    public Connection() {
    }

    /** For tests: run the protocols over arbitrary streams. */
    public Connection(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    public void open(String host, int port, Log log) throws IOException {
        log.line(L.t("Connecting: ", "接続中: ") + host + ":" + port);
        Socket s = new Socket();
        socket = s;
        if (aborted) {
            throw new IOException(L.t("Cancelled", "中止しました"));
        }
        s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT);
        s.setSoTimeout(READ_TIMEOUT);
        in = new BufferedInputStream(s.getInputStream(), 4096);
        out = new BufferedOutputStream(s.getOutputStream(), 4096);
    }

    public void startTls(String host, int port, Trust trust, Log log) throws IOException {
        if (in.available() > 0) {
            // Plaintext injected before the handshake must never be trusted.
            throw new IOException(L.t("Unexpected data before TLS started", "TLS開始前に余分なデータを受信しました"));
        }
        tls = Tls.handshake(socket.getInputStream(), socket.getOutputStream(), host, port, trust, log);
        in = new BufferedInputStream(tls.getInputStream(), 4096);
        out = new BufferedOutputStream(tls.getOutputStream(), 4096);
    }

    public boolean isSecure() {
        return tls != null;
    }

    /** Reads up to LF and returns the line without CR LF, or throws at end of stream. */
    public byte[] readLineBytes() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        while (true) {
            int c = in.read();
            if (c < 0) {
                throw new IOException(L.t("The server closed the connection", "サーバーが接続を閉じました"));
            }
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                bos.write(c);
                if (bos.size() > MAX_LINE) {
                    throw new IOException(L.t("Response line too long", "応答の行が長すぎます"));
                }
            }
        }
        return bos.toByteArray();
    }

    public int read(byte[] buf, int len) throws IOException {
        int n = in.read(buf, 0, len);
        if (n < 0) {
            throw new IOException(L.t("The server closed the connection", "サーバーが接続を閉じました"));
        }
        return n;
    }

    public String readLine() throws IOException {
        return new String(readLineBytes(), "UTF-8");
    }

    public void write(String s) throws IOException {
        if (out == null) {
            // logout/quit after a failed connect must not mask the real error.
            throw new IOException(L.t("Not connected", "未接続です"));
        }
        out.write(s.getBytes("UTF-8"));
    }

    /** Copies a whole stream, for messages too large to hold in memory. */
    public void write(InputStream data) throws IOException {
        if (out == null) {
            throw new IOException(L.t("Not connected", "未接続です"));
        }
        byte[] buf = new byte[4096];
        int n;
        while ((n = data.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    public void writeLine(String s) throws IOException {
        write(s);
        write("\r\n");
        out.flush();
    }

    public void close() {
        try {
            if (tls != null) {
                tls.close();
            }
        } catch (IOException ignored) {
        }
        closeSocket();
    }

    /** May be called from another thread to cancel a blocking operation. */
    public void abort() {
        aborted = true;
        closeSocket();
    }

    private void closeSocket() {
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
