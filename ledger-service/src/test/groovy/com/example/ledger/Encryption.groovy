package com.example.ledger

import spock.util.concurrent.PollingConditions

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.util.concurrent.TimeUnit

/** Switches TLS on in the PostgreSQL of the tests, with a certificate that lives as long as the tests. */
class Encryption implements AutoCloseable {

    Encryption() {
        def folder = Files.createTempDirectory('ledger-tls')
        def store = folder.resolve('store.p12')
        def made = [System.getProperty('java.home') + '/bin/keytool', '-genkeypair', '-alias', 'test', '-keyalg', 'RSA', '-dname', 'CN=localhost',
                    '-storetype', 'PKCS12', '-storepass', 'test-only', '-keystore', store.toString()].execute()
        assert made.waitFor(30, TimeUnit.SECONDS) && made.exitValue() == 0
        def keys = KeyStore.getInstance(store.toFile(), 'test-only'.toCharArray())
        def certificate = folder.resolve('server.crt')
        def key = folder.resolve('server.key')
        Files.writeString(certificate, pem('CERTIFICATE', keys.getCertificate('test').encoded))
        Files.createFile(key, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString('rw-------')))
        Files.writeString(key, pem('PRIVATE KEY', keys.getKey('test', 'test-only'.toCharArray()).encoded))
        set('ssl_cert_file', "'$certificate'")
        set('ssl_key_file', "'$key'")
        set('ssl', 'on')
        run('SELECT pg_reload_conf()')
        new PollingConditions(timeout: 5, delay: 0.05).eventually {
            assert LedgerSpecification.JDBC.sql('SHOW ssl').query(String).single() == 'on'
        }
    }

    private static String pem(String name, byte[] content) {
        "-----BEGIN $name-----\n${Base64.getMimeEncoder(64, '\n'.bytes).encodeToString(content)}\n-----END $name-----\n"
    }

    private void set(String setting, String value) {
        run("ALTER SYSTEM SET $setting = $value".toString())
    }

    private static void run(String sql) {
        def connection = LedgerSpecification.DATABASE.connection
        connection.createStatement().execute(sql)
        connection.close()
    }

    @Override
    void close() {
        ['ssl', 'ssl_cert_file', 'ssl_key_file'].each { run("ALTER SYSTEM RESET $it".toString()) }
        run('SELECT pg_reload_conf()')
    }
}
