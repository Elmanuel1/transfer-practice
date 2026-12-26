package com.example.ledger

/** Stands between an app and a server that it calls. When it is silent, no byte goes through, and no connection closes. */
class SilentNetwork implements AutoCloseable {

    final ServerSocket server = new ServerSocket()
    final List<Socket> sockets = [].asSynchronized()
    volatile boolean silent
    /** Bytes in one direction of one connection. */
    volatile long silentAfter = Long.MAX_VALUE

    SilentNetwork(int target) {
        server.receiveBufferSize = 4096
        server.bind(new InetSocketAddress('127.0.0.1', 0))
        Thread.startDaemon {
            try {
                while (true) {
                    def app = server.accept()
                    def database = new Socket('127.0.0.1', target)
                    sockets.addAll([app, database])
                    Thread.startDaemon { copy(app, database) }
                    Thread.startDaemon { copy(database, app) }
                }
            } catch (IOException ignored) {
                // The test has ended.
            }
        }
    }

    private void copy(Socket from, Socket to) {
        def bytes = new byte[4096]
        long copied = 0
        try {
            while (true) {
                while (silent) {
                    sleep(10)
                }
                def count = from.inputStream.read(bytes)
                if (count < 0) {
                    to.close()
                    return
                }
                while (silent) {
                    sleep(10)
                }
                to.outputStream.write(bytes, 0, count)
                copied += count
                silent |= copied > silentAfter
            }
        } catch (IOException ignored) {
            to.close()
        }
    }

    @Override
    void close() {
        silent = false
        server.close()
        sockets*.close()
    }
}
