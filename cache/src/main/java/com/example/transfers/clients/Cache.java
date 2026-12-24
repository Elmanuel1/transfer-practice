package com.example.transfers.clients;

import java.util.List;
import org.springframework.lang.CheckReturnValue;

/** Copies of values that are stored elsewhere, each for a short time. */
@CheckReturnValue
public interface Cache<T> {

    CacheResult.Read<T> find(String key);

    CacheResult.Write save(String key, T value);

    /** Tries a few times: an old copy that stays would be used until it expires. */
    CacheResult.Write deleteAll(List<String> keys);
}
