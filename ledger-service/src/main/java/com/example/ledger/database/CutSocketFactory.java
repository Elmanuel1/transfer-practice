package com.example.ledger.database;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.net.SocketFactory;

/**
 * Remembers the sockets below TLS, so that the watchdog can close them. The close of the driver goes through TLS, which
 * first sends a goodbye, and that hangs when the network does. The driver creates this by its name.
 */
public final class CutSocketFactory extends SocketFactory {

    private static final Map<String, Queue<Socket>> OPENED = new ConcurrentHashMap<>();

    private final Queue<Socket> mine;

    /** The driver passes the name that the connection was given. */
    public CutSocketFactory(String connection) {
        mine = OPENED.computeIfAbsent(connection, _ -> new ConcurrentLinkedQueue<>());
    }

    static void cut(String connection) throws IOException {
        for (Socket socket : OPENED.getOrDefault(connection, new ConcurrentLinkedQueue<>())) {
            socket.close();
        }
    }

    static void forget(String connection) {
        OPENED.remove(connection);
    }

    @Override
    public Socket createSocket() throws IOException {
        Socket socket = new Socket();
        // What is not sent yet is dropped at a close, and not sent later by the system.
        socket.setSoLinger(true, 0);
        mine.add(socket);
        return socket;
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return createSocket(InetAddress.getByName(host), port);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        return createSocket(InetAddress.getByName(host), port, localHost, localPort);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        Socket socket = createSocket();
        socket.connect(new InetSocketAddress(host, port));
        return socket;
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        Socket socket = createSocket();
        socket.bind(new InetSocketAddress(localAddress, localPort));
        socket.connect(new InetSocketAddress(address, port));
        return socket;
    }
}
