import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/** A bank that pays each payment after a while. With a limit, it refuses more than so many in any second, with 429. */
public class SlowBank {
    static final Pattern ID = Pattern.compile("\"paymentId\":\"([^\"]+)\"");
    static final ConcurrentHashMap<String, Integer> taken = new ConcurrentHashMap<>();
    static final AtomicInteger open = new AtomicInteger(), mostOpen = new AtomicInteger(), refused = new AtomicInteger(), twice = new AtomicInteger();
    static final ArrayDeque<Long> lastSecond = new ArrayDeque<>();
    static int mostASecond;

    static synchronized boolean allows(int limit) {
        long now = System.nanoTime();
        while (!lastSecond.isEmpty() && now - lastSecond.peek() >= 1_000_000_000L) lastSecond.poll();
        if (limit > 0 && lastSecond.size() >= limit) return false;
        lastSecond.add(now);
        mostASecond = Math.max(mostASecond, lastSecond.size());
        return true;
    }

    static void answer(HttpExchange call, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes();
        call.getResponseHeaders().set("Content-Type", "application/json");
        call.sendResponseHeaders(status, bytes.length);
        try (var out = call.getResponseBody()) { out.write(bytes); }
        call.close();
    }

    public static void main(String[] args) throws Exception {
        int delay = Integer.parseInt(args[1]), limit = Integer.parseInt(args[2]);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])), 8192);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/stats", call -> answer(call, 200, taken.size() + " " + twice + " " + refused + " " + mostOpen + " " + mostASecond));
        server.createContext("/", call -> {
            String body = new String(call.getRequestBody().readAllBytes());
            if (!call.getRequestMethod().equals("POST")) {
                String id = call.getRequestURI().getPath().replaceAll(".*/", "");
                boolean known = taken.containsKey(id);
                answer(call, known ? 200 : 404, "{\"paymentId\":\"" + id + "\",\"status\":\"" + (known ? "ACSC" : "NOT_FOUND") + "\"}");
                return;
            }
            if (!allows(limit)) { refused.incrementAndGet(); answer(call, 429, "{}"); return; }
            var found = ID.matcher(body);
            if (!found.find()) { answer(call, 400, "{}"); return; }
            if (taken.merge(found.group(1), 1, Integer::sum) > 1) twice.incrementAndGet();
            mostOpen.accumulateAndGet(open.incrementAndGet(), Math::max);
            try { Thread.sleep(delay); } catch (InterruptedException e) { return; } finally { open.decrementAndGet(); }
            answer(call, 200, "{\"paymentId\":\"" + found.group(1) + "\",\"status\":\"ACSC\"}");
        });
        server.start();
    }
}
