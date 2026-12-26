package com.example.ledgerreader.config;

import com.example.ledgerreader.exception.DatabaseUrlException;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

/** Refuses a URL whose password would be in the log: the driver takes what is before an @ for a part of the server name. */
@Component
class DatabaseUrlCheck {

    DatabaseUrlCheck(DataSourceProperties database) {
        String url = database.getUrl();
        if (url != null && url.matches("jdbc:postgresql://[^/?]*@.*")) {
            throw new DatabaseUrlException();
        }
    }
}
