-- H2 has no advisory locks. A row that is not committed yet makes a second transaction with the same key wait as well.
CREATE TABLE IF NOT EXISTS advisory_locks (id BIGINT PRIMARY KEY);

CREATE ALIAS IF NOT EXISTS hashtextextended AS '
long hash(String text, long seed) {
    return text.hashCode();
}';

CREATE ALIAS IF NOT EXISTS pg_advisory_xact_lock AS '
void lock(java.sql.Connection connection, long id) throws java.sql.SQLException {
    try (java.sql.PreparedStatement merge = connection.prepareStatement("MERGE INTO advisory_locks KEY (id) VALUES (?)")) {
        merge.setLong(1, id);
        merge.execute();
    }
}';
