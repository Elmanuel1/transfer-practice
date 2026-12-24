package com.example.transfers.clients;

/** How a value is written in the cache. */
public interface CacheFormat<T> {

    String write(T value);

    /** Throws when the text is not such a value. The cache then answers Unreadable. */
    T read(String text);
}
