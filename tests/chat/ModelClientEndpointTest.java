package cn.edu.ustc.scheduler;

import java.io.IOException;

/** Configuration boundary checks only; no key, HTTP request, or Android runtime is used. */
public final class ModelClientEndpointTest {
    private static int checks;
    private static void equal(String actual, String expected) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError("Unexpected endpoint normalization");
    }
    private static void rejected(String value) {
        checks++;
        try { ModelClient.endpoint(value); }
        catch (IOException expected) { return; }
        throw new AssertionError("Unsafe/malformed endpoint was accepted");
    }
    public static void main(String[] args) throws IOException {
        equal(ModelClient.endpoint("https://api.deepseek.com"), "https://api.deepseek.com/chat/completions");
        equal(ModelClient.endpoint("https://example.org/v1/"), "https://example.org/v1/chat/completions");
        equal(ModelClient.endpoint("https://example.org/v1/chat/completions/"), "https://example.org/v1/chat/completions");
        rejected(null);
        rejected("");
        rejected("http://example.org/v1");
        rejected("https://name:secret@example.org/v1");
        rejected("https://example.org/v1?key=secret");
        rejected("https://example.org/v1#fragment");
        rejected("file:///tmp/model");
        rejected("https://bad host/v1");
        System.out.println("ModelClient endpoint: " + checks + " checks passed (no network)");
    }
}
