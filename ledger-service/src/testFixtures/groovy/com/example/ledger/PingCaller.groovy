package com.example.ledger

/** A caller that has a connection and no calls, and sends a ping every few seconds, as gRPC does to see whether a server is there. */
class PingCaller {

    private static final int SETTINGS = 4
    private static final int PING = 6
    private static final int GO_AWAY = 7

    /** Four pings, a little more than 5 seconds apart. gRPC ends the connection at the third one that comes too early. */
    static boolean areAllowed(int port) {
        new Socket('127.0.0.1', port).withCloseable { socket ->
            def out = socket.outputStream
            out.write('PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n'.bytes)
            out.write(frame(SETTINGS))
            out.flush()
            def received = [].asSynchronized()
            Thread.startDaemon { read(socket, received) }
            for (int ping = 0; ping < 4; ping++) {
                sleep(ping == 0 ? 0 : 5_200)
                out.write(frame(PING, new byte[8]))
                out.flush()
            }
            sleep(500)
            received.count(PING) == 4 && !received.contains(GO_AWAY)
        }
    }

    // A frame of HTTP/2: 3 bytes for the length, the type, the flags, and 4 bytes for the stream, which is 0 for the connection.
    private static byte[] frame(int type, byte[] content = new byte[0]) {
        ([0, 0, content.length, type, 0, 0, 0, 0, 0] + content.toList()) as byte[]
    }

    private static void read(Socket socket, List<Integer> received) {
        def input = new DataInputStream(socket.inputStream)
        try {
            while (true) {
                def length = (input.readUnsignedByte() << 16) + input.readUnsignedShort()
                received << input.readUnsignedByte()
                input.skipNBytes(5 + length)
            }
        } catch (IOException ignored) {
            // The server or the test closed the connection.
        }
    }
}
