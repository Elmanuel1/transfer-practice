package com.example.transfers.config;

import java.time.Duration;
import java.util.List;
import java.util.Set;

/** Make it a bean, and the app carries out the requests that arrive on its topic. An app can have several, each with a topic of its own. */
public interface RequestHandler {

    /** No other app may use it: the topics for the retries are named after it. */
    String topic();

    /** The names of the requests that it carries out. Each one gets a counter for the messages whose last try failed. */
    Set<String> requests();

    /**
     * How long to wait before each retry. After the last one, the request is left to the job that asks for its answer. With
     * fewer delays than before, nobody reads the last topic any more, so what waits in it is left to the job too.
     */
    List<Duration> delays();

    /**
     * Carries out what the transfer waits for now. The message can be old or arrive twice, so the transfer has to be read
     * first. Throw to try again after the next delay: there is no answer yet, or it is too early to ask.
     *
     * @param request what the message says that it waited for then
     */
    void handle(String transferId, String request);
}
