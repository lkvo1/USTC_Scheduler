package cn.edu.ustc.scheduler;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;

/** Debug-only protocol contract checks. All connections stay in memory; no credentials are real. */
public final class ModelClientChecks {
    private static final String FAKE_KEY = "contract-test-not-a-real-api-key";
    private static final String CHAT = "合成测试片段：请明天确认实验分工。";
    private static final String PRIVATE_ERROR = "模型返回的私有正文 " + FAKE_KEY + " " + CHAT;
    private int assertions;

    private ModelClientChecks() { }

    public static String run(Context context) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Run contract checks from instrumentation worker");
        return new ModelClientChecks().exercise(context.getApplicationContext());
    }

    private String exercise(Context app) throws Exception {
        String preferenceFile = "model_contract_test_" + UUID.randomUUID();
        SharedPreferences prefs = app.getSharedPreferences(preferenceFile, Context.MODE_PRIVATE);
        try {
            check(prefs.edit().putBoolean("cloud_enabled", true)
                    .putString("model_endpoint", "https://contract.invalid/v1")
                    .putString("model_name", "contract-model")
                    .putString("model_key", FAKE_KEY).commit(), "initialize isolated test settings");

            FakeConnection success = connection(200, "{\"choices\":[{\"message\":{\"content\":\"可能在请求协作。\"},\"finish_reason\":\"stop\"}]}");
            AtomicReference<URL> requestedUrl = new AtomicReference<>();
            String answer = new ModelClient.Request(prefs, CHAT, url -> { requestedUrl.set(url); return success; }).execute();
            check("https://contract.invalid/v1/chat/completions".equals(requestedUrl.get().toString()), "base URL resolves to chat completions");
            check("POST".equals(success.getRequestMethod()), "POST method");
            check(("Bearer " + FAKE_KEY).equals(success.getRequestProperty("Authorization")), "Bearer header uses isolated fake key");
            check("application/json; charset=utf-8".equals(success.getRequestProperty("Content-Type")), "JSON content type");
            check(!success.getInstanceFollowRedirects(), "redirects are disabled");
            check(success.getConnectTimeout() == 15000 && success.getReadTimeout() == 40000, "finite connect and read timeouts");
            check(success.getDoOutput() && success.fixedLength() == success.upload.size(), "fixed request length and output enabled");
            JSONObject payload = new JSONObject(success.upload.toString("UTF-8"));
            check("contract-model".equals(payload.getString("model")), "configured model is serialized");
            check(!payload.getBoolean("stream") && payload.getInt("max_tokens") == 1200, "bounded non-stream request");
            check(!payload.has("thinking"), "generic endpoint does not receive provider-specific options");
            JSONArray messages = payload.getJSONArray("messages");
            check(messages.length() == 2 && "system".equals(messages.getJSONObject(0).getString("role")), "system guidance is separate");
            check("user".equals(messages.getJSONObject(1).getString("role"))
                    && ("请分析以下可见聊天片段：\n\n" + CHAT).equals(messages.getJSONObject(1).getString("content")), "input is serialized as user data");
            check(!payload.toString().contains(FAKE_KEY), "API key is not in JSON body");
            check(answer.contains("云端 AI 参考") && answer.contains("可能在请求协作。"), "200 response extracts assistant content");
            check(success.disconnected, "successful connection is released");

            prefs.edit().putString("model_endpoint", "https://api.deepseek.com").commit();
            FakeConnection deepseek = connection(200, "{\"choices\":[{\"message\":{\"content\":\"测试建议\"},\"finish_reason\":\"length\"}]}");
            String truncated = request(prefs, deepseek).execute();
            check("disabled".equals(new JSONObject(deepseek.upload.toString("UTF-8")).getJSONObject("thinking").getString("type")), "DeepSeek-specific non-thinking option");
            check(truncated.contains("建议可能不完整"), "length finish reason is disclosed");
            prefs.edit().putString("model_endpoint", "https://contract.invalid/v1").commit();

            int[] statuses = {401, 429, 503};
            String[] hints = {"API 密钥", "请求过于频繁", "暂时不可用"};
            for (int i = 0; i < statuses.length; i++) {
                FakeConnection error = connection(statuses[i], PRIVATE_ERROR);
                String failure = failure(request(prefs, error));
                check(failure.contains(hints[i]) && failure.contains(Integer.toString(statuses[i])), "HTTP status has actionable localized error");
                assertRedacted(failure);
                check(!error.errorBodyRead && !error.successBodyRead, "HTTP error body is never exposed or read");
                check(error.disconnected, "HTTP failure releases connection");
            }
            FakeConnection redirect = connection(302, PRIVATE_ERROR);
            check(failure(request(prefs, redirect)).contains("重定向"), "redirect is rejected");
            check(!redirect.getInstanceFollowRedirects(), "redirect never forwards credentials");

            FakeConnection malformed = connection(200, "not JSON: " + PRIVATE_ERROR);
            check(failure(request(prefs, malformed)).contains("响应格式"), "malformed JSON becomes safe format error");
            check(malformed.disconnected, "malformed response releases connection");
            check(failure(request(prefs, connection(200, "{\"choices\":[]}"))).contains("未返回可用建议"), "missing choices is rejected");
            check(failure(request(prefs, connection(200, "{\"choices\":[{\"message\":{\"content\":null}}]}"))).contains("未返回文字建议"), "null assistant content is rejected");

            FakeConnection ioFailure = connection(200, "{}");
            ioFailure.outputFailure = new IOException(PRIVATE_ERROR);
            String safeIo = failure(request(prefs, ioFailure));
            check(safeIo.contains("网络请求失败"), "arbitrary network exception gets generic error");
            assertRedacted(safeIo);
            check(ioFailure.disconnected, "network failure releases connection");
            FakeConnection timeout = connection(200, "{}");
            timeout.outputFailure = new SocketTimeoutException(PRIVATE_ERROR);
            String safeTimeout = failure(request(prefs, timeout));
            check(safeTimeout.contains("超时"), "timeout gets actionable message");
            assertRedacted(safeTimeout);

            AtomicInteger opened = new AtomicInteger();
            ModelClient.ConnectionFactory counter = url -> { opened.incrementAndGet(); return connection(200, "{}"); };
            prefs.edit().putBoolean("cloud_enabled", false).commit();
            check(failure(new ModelClient.Request(prefs, CHAT, counter)).contains("尚未启用"), "cloud switch is enforced");
            check(opened.get() == 0, "disabled cloud never opens a connection");
            prefs.edit().putBoolean("cloud_enabled", true).commit();
            ModelClient.Request canceled = new ModelClient.Request(prefs, CHAT, counter);
            canceled.cancel();
            check(failure(canceled).contains("取消") && opened.get() == 0, "pre-canceled request never opens a connection");

            FakeConnection disabledBeforeSend = connection(200, "{}");
            ModelClient.Request changingPrefs = new ModelClient.Request(prefs, CHAT, url -> {
                prefs.edit().putBoolean("cloud_enabled", false).commit();
                return disabledBeforeSend;
            });
            check(failure(changingPrefs).contains("取消") && disabledBeforeSend.upload.size() == 0, "switch is rechecked before upload");
            prefs.edit().putBoolean("cloud_enabled", true).commit();

            FakeConnection waiting = connection(200, "{}");
            waiting.blockResponse = true;
            ModelClient.Request inFlight = request(prefs, waiting);
            AtomicReference<Throwable> workerFailure = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try { inFlight.execute(); workerFailure.set(new AssertionError("Canceled response returned success")); }
                catch (Throwable e) { workerFailure.set(e); }
            }, "model-contract-cancel");
            worker.start();
            try {
                check(waiting.enteredResponse.await(3, TimeUnit.SECONDS), "request reaches waiting response state");
                inFlight.cancel();
                worker.join(3000);
                check(!worker.isAlive() && waiting.disconnected, "in-flight cancellation closes connection and releases worker");
                check(workerFailure.get() instanceof IOException
                        && workerFailure.get().getMessage().contains("取消"), "in-flight cancellation returns localized cancellation");
            } finally {
                inFlight.cancel();
                worker.interrupt();
                worker.join(1000);
            }

            CountDownLatch mainChecked = new CountDownLatch(1);
            AtomicReference<String> mainError = new AtomicReference<>();
            new Handler(Looper.getMainLooper()).post(() -> {
                try { new ModelClient.Request(prefs, CHAT, counter).execute(); mainError.set("unexpected success"); }
                catch (IOException expected) { mainError.set(expected.getMessage()); }
                finally { mainChecked.countDown(); }
            });
            check(mainChecked.await(3, TimeUnit.SECONDS) && mainError.get().contains("后台线程"), "main thread network use is rejected");
            check(opened.get() == 0, "main thread guard runs before opening a connection");

            AtomicInteger liveOpened = new AtomicInteger();
            ModelClient.ConnectionFactory liveCounter = url -> {
                liveOpened.incrementAndGet();
                return connection(200, "{\"choices\":[{\"message\":{\"content\":\"仅用于实时模式契约的合成回复\"}}]}");
            };
            prefs.edit().remove("cloud_live_enabled").commit();
            check(!ModelClient.liveConfigured(prefs), "live cloud defaults to off");
            check(failure(new ModelClient.Request(prefs, CHAT, liveCounter, true)).contains("实时 AI 尚未启用"), "live request enforces default-off gate");
            check(liveOpened.get() == 0, "default live setting never opens a connection");
            prefs.edit().putBoolean("cloud_live_enabled", true).putBoolean("cloud_enabled", false).commit();
            check(!ModelClient.liveConfigured(prefs), "live mode also requires global cloud opt-in");
            failure(new ModelClient.Request(prefs, CHAT, liveCounter, true));
            check(liveOpened.get() == 0, "live-only opt-in does not open a connection");
            prefs.edit().putBoolean("cloud_enabled", true).remove("model_key").commit();
            check(!ModelClient.liveConfigured(prefs), "live mode requires configured key");
            failure(new ModelClient.Request(prefs, CHAT, liveCounter, true));
            check(liveOpened.get() == 0, "missing key prevents live network access");
            prefs.edit().putString("model_key", FAKE_KEY).remove("model_name").commit();
            check(!ModelClient.liveConfigured(prefs), "live mode requires configured model");
            failure(new ModelClient.Request(prefs, CHAT, liveCounter, true));
            check(liveOpened.get() == 0, "missing model prevents live network access");
            prefs.edit().putString("model_name", "contract-model").putString("model_endpoint", "http://contract.invalid").commit();
            check(!ModelClient.liveConfigured(prefs), "live mode requires valid HTTPS endpoint");
            failure(new ModelClient.Request(prefs, CHAT, liveCounter, true));
            check(liveOpened.get() == 0, "invalid endpoint prevents live network access");
            prefs.edit().putString("model_endpoint", "https://contract.invalid/v1").commit();
            check(ModelClient.liveConfigured(prefs), "fully opted-in configured live mode is eligible");
            check(new ModelClient.Request(prefs, CHAT, liveCounter, true).execute().contains("合成回复")
                    && liveOpened.get() == 1, "eligible live request uses normal bounded client path");

            FakeConnection disabledLive = connection(200, "{}");
            ModelClient.Request changedLive = new ModelClient.Request(prefs, CHAT, url -> {
                prefs.edit().putBoolean("cloud_live_enabled", false).commit();
                return disabledLive;
            }, true);
            check(failure(changedLive).contains("实时 AI 已关闭") && disabledLive.upload.size() == 0,
                    "live opt-in is rechecked immediately before upload");

            return "PASS: ModelClient " + assertions + " assertions · 内存 HTTPS 契约（请求/认证/200/401/429/5xx/JSON/脱敏/开关/取消/线程/实时模式双开关及配置门槛）；未联网、未读取真实模型配置\n";
        } finally {
            prefs.edit().clear().commit();
            app.deleteSharedPreferences(preferenceFile);
        }
    }

    private ModelClient.Request request(SharedPreferences prefs, FakeConnection connection) {
        return new ModelClient.Request(prefs, CHAT, url -> connection);
    }
    private static FakeConnection connection(int status, String body) throws IOException {
        return new FakeConnection(new URL("https://contract.invalid/v1/chat/completions"), status, body);
    }
    private String failure(ModelClient.Request request) throws IOException {
        try { request.execute(); }
        catch (IOException expected) { return expected.getMessage() == null ? "" : expected.getMessage(); }
        throw new AssertionError("Expected a client failure");
    }
    private void assertRedacted(String message) {
        check(!message.contains(FAKE_KEY) && !message.contains(CHAT) && !message.contains(PRIVATE_ERROR)
                && !message.contains("contract.invalid"), "error excludes key, text, body and endpoint");
    }
    private void check(boolean pass, String label) {
        assertions++;
        if (!pass) throw new AssertionError("ModelClient contract: " + label);
    }

    private static final class FakeConnection extends HttpsURLConnection {
        final ByteArrayOutputStream upload = new ByteArrayOutputStream();
        final CountDownLatch enteredResponse = new CountDownLatch(1);
        final CountDownLatch releaseResponse = new CountDownLatch(1);
        final int status;
        final byte[] response;
        volatile boolean disconnected;
        volatile boolean blockResponse;
        boolean errorBodyRead;
        boolean successBodyRead;
        IOException outputFailure;

        FakeConnection(URL url, int status, String response) {
            super(url);
            this.status = status;
            this.response = response.getBytes(StandardCharsets.UTF_8);
        }
        int fixedLength() { return fixedContentLength; }
        @Override public OutputStream getOutputStream() throws IOException {
            if (outputFailure != null) throw outputFailure;
            return upload;
        }
        @Override public int getResponseCode() throws IOException {
            if (blockResponse) {
                enteredResponse.countDown();
                try {
                    if (!releaseResponse.await(5, TimeUnit.SECONDS)) throw new IOException("fake response timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(PRIVATE_ERROR);
                }
                if (disconnected) throw new IOException(PRIVATE_ERROR);
            }
            return status;
        }
        @Override public InputStream getInputStream() { successBodyRead = true; return new ByteArrayInputStream(response); }
        @Override public InputStream getErrorStream() { errorBodyRead = true; return new ByteArrayInputStream(response); }
        @Override public void disconnect() { disconnected = true; releaseResponse.countDown(); }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { throw new AssertionError("No real connection is permitted in a contract check"); }
        @Override public String getCipherSuite() { return "IN_MEMORY_TEST_ONLY"; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() { return new Certificate[0]; }
    }
}
