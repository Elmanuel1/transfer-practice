package com.example.transfers.config;

import java.time.Duration;
import java.util.List;

/** Make it a bean, and the app carries out the requests that arrive on its topic. */
public interface RequestHandler {

    /** No other app may use it: the topics for the retries are named after it. */
    String topic();

    /** How long to wait before each retry. After the last one, the request is left to the job that asks for its answer. */
    List<Duration> delays();

    /**
     * Carries out what the transfer waits for now. The message can be old or arrive twice, so the transfer has to be read
     * first. An exception means that there is no answer yet, and the request is tried again.
     */
    void handle(String transferId);
}
