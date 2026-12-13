package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Synchronous OVSA itinerary transport; call only on a background executor. */
public final class OvsaClient {
    private static final int MAX_REQUEST = 8 * 1024;
    private static final int MAX_RESPONSE = 16 * 1024;
    private static final int CONNECT_MS = 4_000;
    private static final int READ_MS = 50_000;  // Adapter normally times out at 45 s.
    private static final int TOTAL_MS = 55_000;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.:-]{1,96}");
    private static final Pattern CLOCK = Pattern.compile("(?:[01][0-9]|2[0-3]):[0-5][0-9]");
    private final URL endpoint;
    private final boolean demo, mapDraft;
    private final int connectMs, readMs, totalMs;

    public static OvsaClient forHttps(String fullUrl) {
        return new OvsaClient(fullUrl, false, CONNECT_MS, READ_MS, TOTAL_MS);
    }

    /** Only pass BuildConfig.DEBUG (or the equivalent build-variant constant), not user input. */
    public static OvsaClient forDemo(String fullUrl, boolean debugBuild) {
        if (!debugBuild) throw new IllegalArgumentException("HTTP_OVSA_DEMO_REQUIRES_DEBUG");
        return new OvsaClient(fullUrl, true, CONNECT_MS, READ_MS, TOTAL_MS);
    }

    public static OvsaClient forMapDraft(String fullUrl, boolean debugBuild) {
        boolean local = debugBuild && hasHttpScheme(fullUrl);
        return new OvsaClient(fullUrl, local, CONNECT_MS, READ_MS, TOTAL_MS, true);
    }

    /** Scheme names are case-insensitive, as in endpoint() below:
     *  "HTTP://127.0.0.1.../api/plan-trip" is the same local debug
     *  endpoint as its lowercase spelling (#169). Every caller deciding
     *  "is this the local HTTP debug endpoint" shares this check. */
    static boolean hasHttpScheme(String url) {
        return url.regionMatches(true, 0, "http://", 0, 7);
    }

    /**
     * Retry-After (RFC 9110 §10.2.3) as a wait in milliseconds:
     * delay-seconds or an HTTP-date, capped at 15 s like the receipt
     * waits (#364). A date is measured from the response's own Date
     * header when present, so gateway/client clock skew does not
     * stretch or erase the advertised delay. Absent, past or
     * unreadable values yield 0 and the caller uses its own pause.
     * Shared by the plan-trip poll and the map-draft 202 wait, which
     * read the same header.
     */
    static int retryAfterMs(String value, long responseDateMs, long nowMs) {
        if (value == null) return 0;
        String trimmed = value.trim();
        // delay-seconds is 1*DIGIT (#799): leading zeros are valid.
        // Validate every digit, but cap while accumulating to avoid overflow.
        if (trimmed.matches("[0-9]+")) {
            int seconds = 0;
            for (int i = 0; i < trimmed.length() && seconds < 15; i++)
                seconds = seconds * 10 + (trimmed.charAt(i) - '0');
            return Math.min(15, seconds) * 1_000;
        }
        long targetMs = httpDateMs(trimmed);
        if (targetMs <= 0) return 0;
        long delayMs = targetMs - (responseDateMs > 0 ? responseDateMs : nowMs);
        return delayMs <= 0 ? 0 : (int) Math.min(15_000, delayMs);
    }

    /** IMF-fixdate, plus the obsolete RFC 850 and asctime forms a
     *  recipient must still parse (RFC 9110 §5.6.7); 0 if none fit. */
    private static long httpDateMs(String value) {
        java.time.format.DateTimeFormatter[] formats = {
            java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
            java.time.format.DateTimeFormatter.ofPattern(
                "EEEE, dd-MMM-yy HH:mm:ss zzz", Locale.US),
            java.time.format.DateTimeFormatter.ofPattern(
                "EEE MMM d HH:mm:ss uuuu", Locale.US),
        };
        String normalized = value.replaceAll("\\s+", " ");
        for (java.time.format.DateTimeFormatter format : formats) {
            try {
                return java.time.ZonedDateTime.parse(normalized, format)
                    .toInstant().toEpochMilli();
            } catch (RuntimeException notThisFormat) {
                try {
                    return java.time.LocalDateTime.parse(normalized, format)
                        .toInstant(java.time.ZoneOffset.UTC).toEpochMilli();
                } catch (RuntimeException alsoNot) {
                    // Try the next HTTP-date form.
                }
            }
        }
        return 0;
    }

    OvsaClient(String fullUrl, boolean demo, int connectMs, int readMs, int totalMs) {
        this(fullUrl, demo, connectMs, readMs, totalMs, false);
    }

    private OvsaClient(String fullUrl, boolean demo, int connectMs, int readMs, int totalMs, boolean mapDraft) {
        this.mapDraft = mapDraft;
        this.endpoint = endpoint(fullUrl, demo, mapDraft ? "/api/plan-trip" : "/api/itinerary");
        this.demo = demo;
        this.connectMs = connectMs;
        this.readMs = readMs;
        this.totalMs = totalMs;
    }

    static URL endpoint(String url, boolean demo, String expectedPath) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if ((demo ? !"http".equalsIgnoreCase(uri.getScheme()) : !"https".equalsIgnoreCase(uri.getScheme()))
                || host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !expectedPath.equals(uri.getRawPath())
                || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw new IllegalArgumentException();
            }
            if (demo && !localHost(host)) throw new IllegalArgumentException();
            return uri.toURL();
        } catch (IOException | RuntimeException invalid) {
            throw new IllegalArgumentException("INVALID_OVSA_ENDPOINT");
        }
    }

    private static boolean localHost(String host) {
        return "127.0.0.1".equals(host) || "10.0.2.2".equals(host) || "localhost".equalsIgnoreCase(host);
    }

    public enum Problem {
        INVALID_REQUEST, BUSY, TIMED_OUT, UNAVAILABLE, INVALID_REPLY, HTTP_ERROR,
        /** The owner stopped the native trip task; not a reply defect. */
        STOPPED,
        /** The worker explicitly could not plan this trip. */
        PLAN_UNAVAILABLE,
        /** The phone abandoned this receipt (410); waiting was cancelled. */
        CANCELLED,
        /** The service has no such planning endpoint (404 on submit, #252). */
        ENDPOINT_NOT_FOUND,
        /** Accepted, but the receipt is unknown when polled (#252). */
        RECEIPT_UNKNOWN
    }

    public enum Transport {
        WALK, PUBLIC_TRANSIT, TAXI
    }

    public static final class Failure extends IOException {
        public final Problem problem;
        /** 0 if no HTTP status was received. */
        public final int status;
        /**
         * True when the response carried an explicit {@code {"error":...}}
         * terminal body: a definite answer from the Connector, as opposed
         * to a bare gateway response (HTML, plain text, empty) that says
         * nothing about the receipt itself (#151).
         */
        final boolean explicitError;
        /**
         * The response's advertised Retry-After delay in
         * milliseconds (capped, date form anchored on the
         * response Date), or 0 when absent/unusable. Only a
         * caller allowed to revisit the original receipt spends
         * it; a definite submit rejection stays terminal.
         */
        final int retryAfterMs;

        Failure(Problem problem, int status) {
            this(problem, status, false);
        }

        Failure(Problem problem, int status, boolean explicitError) {
            this(problem, status, explicitError, 0);
        }

        Failure(Problem problem, int status, boolean explicitError,
                int retryAfterMs) {
            super(problem.name());
            this.problem = problem;
            this.status = status;
            this.explicitError = explicitError;
            this.retryAfterMs = retryAfterMs;
        }
    }

    public static final class Poi {
        public final String id, name;
        public Poi(String id, String name) {
            // Do not normalize, hash, trim or replace provider IDs; the response joins on this id.
            if (id == null || !ID.matcher(id).matches() || !text(name, 120)) {
                throw new IllegalArgumentException("INVALID_OVSA_POI");
            }
            this.id = id;
            this.name = name;
        }
    }

    public static final class Stop {
        public final String placeId, arrival, departure;
        private Stop(String placeId, String arrival, String departure) {
            this.placeId = placeId;
            this.arrival = arrival;
            this.departure = departure;
        }
    }

    public static final class Leg {
        public final String fromPlaceId, toPlaceId;
        public final Transport mode;
        public final int minutes;

        private Leg(String fromPlaceId, String toPlaceId, Transport mode, int minutes) {
            this.fromPlaceId = fromPlaceId;
            this.toPlaceId = toPlaceId;
            this.mode = mode;
            this.minutes = minutes;
        }
    }

    public static final class Plan {
        public final List<Stop> stops;
        public final List<Leg> legs;
        public final List<String> tips;

        private Plan(List<Stop> stops, List<Leg> legs, List<String> tips) {
            this.stops = Collections.unmodifiableList(stops);
            this.legs = Collections.unmodifiableList(legs);
            this.tips = Collections.unmodifiableList(tips);
        }
    }

    public Plan plan(List<Poi> places) throws Failure {
        return plan(places, null);
    }

    /**
     * Sends exactly three different POIs. A present, non-blank preference is sent only once,
     * and requires the accompanying optional-preferences bridge version. No automatic retries.
     */
    public Plan plan(List<Poi> places, String preferences) throws Failure {
        if (mapDraft) throw new Failure(Problem.INVALID_REQUEST, 0);
        final byte[] request;
        final Set<String> originalIds = new HashSet<>();
        try {
            if (places == null || places.size() != 3) throw new Failure(Problem.INVALID_REQUEST, 0);
            JSONArray jsonPlaces = new JSONArray();
            for (Poi place : places) {
                if (place == null || !originalIds.add(place.id)) throw new Failure(Problem.INVALID_REQUEST, 0);
                jsonPlaces.put(new JSONObject().put("id", place.id).put("name", place.name));
            }
            JSONObject body = new JSONObject().put("places", jsonPlaces);
            if (preferences != null && !preferences.trim().isEmpty()) {
                if (!text(preferences, 120)) throw new Failure(Problem.INVALID_REQUEST, 0);
                body.put("preferences", preferences);
            }
            request = body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException invalid) {
            throw new Failure(Problem.INVALID_REQUEST, 0);
        }
        return exchange(request, json -> parse(json, originalIds));
    }

    MapDraftWire.Reply planMapDraft(ItineraryRoute selected, String goal) throws Failure {
        return exchange(mapDraftRequest(selected, goal), json -> MapDraftWire.parse(json, selected));
    }

    MapDraftWire.Step beginDraftReceipt(ItineraryRoute selected, String goal, String receipt) throws Failure {
        return beginDraftReceipt(selected, goal, receipt, 8_000);
    }

    /**
     * Submit with at most {@code budgetMs} for connect, write and read
     * combined, so the caller can keep the exchange inside a total
     * wait deadline instead of granting a fresh allowance (#402).
     */
    MapDraftWire.Step beginDraftReceipt(ItineraryRoute selected, String goal, String receipt,
                                        int budgetMs) throws Failure {
        return draftReceiptStep(endpoint, mapDraftRequest(selected, goal), selected, receipt, budgetMs);
    }

    MapDraftWire.Step checkDraftReceipt(ItineraryRoute selected, String receipt) throws Failure {
        return checkDraftReceipt(selected, receipt, 8_000);
    }

    /** Poll the same receipt within {@code budgetMs}; never resubmits. */
    MapDraftWire.Step checkDraftReceipt(ItineraryRoute selected, String receipt, int budgetMs)
            throws Failure {
        if (!mapDraft) throw new Failure(Problem.INVALID_REQUEST, 0);
        try {
            return draftReceiptStep(new URL(endpoint, "/api/plan-trip/status"), null, selected,
                receipt, budgetMs);
        } catch (java.net.MalformedURLException impossible) {
            throw new IllegalArgumentException("INVALID_OVSA_ENDPOINT");
        }
    }

    private MapDraftWire.Step draftReceiptStep(URL target, byte[] request, ItineraryRoute selected,
                                               String receipt, int budgetMs)
            throws Failure {
        return exchange(target, request, receipt, Math.max(1, Math.min(8_000, budgetMs)),
            (json, code, retry, taskHeader, responseDateMs) ->
                MapDraftWire.step(json, code, retry, taskHeader, responseDateMs, selected));
    }

    private byte[] mapDraftRequest(ItineraryRoute selected, String goal) throws Failure {
        if (!mapDraft || selected == null || !text(goal, 240, true)) throw new Failure(Problem.INVALID_REQUEST, 0);
        try {
            return MapDraftWire.request(selected, goal).getBytes(StandardCharsets.UTF_8);
        } catch (JSONException invalid) {
            throw new Failure(Problem.INVALID_REQUEST, 0);
        }
    }

    private interface Decoder<T> { T read(String json) throws JSONException, Failure; }
    private interface HttpDecoder<T> {
        T read(String json, int status, String retryAfter, String taskHeader,
               long responseDateMs) throws JSONException, Failure;
    }

    private <T> T exchange(byte[] request, Decoder<T> decoder) throws Failure {
        return exchange(endpoint, request, null, totalMs,
            (json, status, retryAfter, taskHeader, responseDateMs) -> decoder.read(json));
    }

    private <T> T exchange(URL target, byte[] request, String receipt, int budgetMs, HttpDecoder<T> decoder)
            throws Failure {
        if (request != null && request.length > MAX_REQUEST) throw new Failure(Problem.INVALID_REQUEST, 0);
        HttpURLConnection connection = null;
        int status = 0;
        long deadline = System.nanoTime() + budgetMs * 1_000_000L;
        try {
            // The emulator/ADB endpoint must always go directly to the dev host.
            connection = (HttpURLConnection) (demo ? target.openConnection(java.net.Proxy.NO_PROXY) : target.openConnection());
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Math.min(connectMs, remaining(deadline)));
            connection.setReadTimeout(Math.min(readMs, remaining(deadline)));
            connection.setRequestMethod(request == null ? "GET" : "POST");
            connection.setRequestProperty("Accept", "application/json");
            if (receipt != null) {
                connection.setRequestProperty("Authorization", "Bearer " + receipt);
                if (request != null) connection.setRequestProperty("Prefer", "respond-async");
            }
            if (request != null) {
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(request.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(request);
                }
            }
            connection.setReadTimeout(Math.min(readMs, remaining(deadline)));
            status = connection.getResponseCode();
            if (status != 200 && (receipt == null || status != 202)) {
                throw failure(connection, status, deadline, readMs);
            }
            String type = connection.getContentType();
            if (type == null || !"application/json".equals(type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT))
                    || connection.getContentLengthLong() > MAX_RESPONSE) {
                // A 202 receipt is still pending even when this representation
                // is rejected. Keep its valid pacing hint, not its body (#826).
                int wait = receipt != null && status == 202
                    ? retryAfterMs(connection.getHeaderField("Retry-After"),
                        connection.getHeaderFieldDate("Date", 0), System.currentTimeMillis())
                    : 0;
                throw new Failure(Problem.INVALID_REPLY, status, false, wait);
            }
            try (InputStream in = connection.getInputStream()) {
                // Only a pending GET on the original receipt can carry a native milestone.
                String taskHeader = request == null && receipt != null && status == 202
                    ? connection.getHeaderField("X-Travel-Native-Task") : null;
                // The response Date anchors a date-form Retry-After
                // against gateway/phone clock skew (#633), exactly
                // as the plan-trip entry already reads it (#364).
                return decoder.read(readResponse(in, connection, deadline, readMs, status), status,
                    connection.getHeaderField("Retry-After"), taskHeader,
                    connection.getHeaderFieldDate("Date", 0));
            }
        } catch (Failure failure) {
            throw failure;
        } catch (SocketTimeoutException timeout) {
            throw new Failure(Problem.TIMED_OUT, status);
        } catch (CharacterCodingException | JSONException | StackOverflowError badReply) {
            throw new Failure(Problem.INVALID_REPLY, status);
        } catch (IOException unreachable) {
            throw new Failure(Problem.UNAVAILABLE, status);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static int remaining(long deadline) throws SocketTimeoutException {
        long millis = (deadline - System.nanoTime()) / 1_000_000L;
        if (millis <= 0) throw new SocketTimeoutException();
        return (int) millis;
    }

    /**
     * Bounded body read. Overflow keeps the caller's actual HTTP
     * status (#639): a chunked 202 waiting body over the cap is
     * still a pending receipt to repoll, not a damaged final 200
     * draft, exactly as the Content-Length path above reports it.
     */
    static String readResponse(InputStream in, HttpURLConnection connection, long deadline, int readMs, int status) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        while (true) {
            connection.setReadTimeout(Math.min(readMs, remaining(deadline)));
            int count = in.read(buffer);
            if (count == -1) break;
            if (out.size() + count > MAX_RESPONSE) throw new Failure(Problem.INVALID_REPLY, status);
            out.write(buffer, 0, count);
        }
        remaining(deadline);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(out.toByteArray())).toString();
    }

    static Problem classify(int status) {
        if (status == 400 || status == 413 || status == 415 || status == 422) return Problem.INVALID_REQUEST;
        if (status == 410) return Problem.CANCELLED;
        if (status == 429) return Problem.BUSY;
        if (status == 408 || status == 504) return Problem.TIMED_OUT;
        if (status == 502) return Problem.INVALID_REPLY;
        if (status == 500 || status == 503) return Problem.UNAVAILABLE;
        return Problem.HTTP_ERROR;
    }

    /**
     * Terminal 502s share a status but not a meaning, so the server's error
     * code decides: an owner stop, an explicit cannot-plan, a damaged reply
     * and a temporarily unavailable service must not collapse into one
     * message. Unknown or absent codes keep the status fallback.
     */
    static Problem classify(int status, String errorCode) {
        if (errorCode != null) {
            switch (errorCode) {
                case "plan_trip_stopped": return Problem.STOPPED;
                case "plan_trip_unavailable":
                case "ovsa_plan_unavailable": return Problem.PLAN_UNAVAILABLE;
                case "plan_trip_failed":
                case "connector_pipe_failed": return Problem.UNAVAILABLE;
                case "invalid_ovsa_reply":
                case "invalid_plan_trip_proposal":
                case "invalid_map_draft_reply":
                case "ovsa_reply_too_large": return Problem.INVALID_REPLY;
                case "trip_receipt_cancelled": return Problem.CANCELLED;
                case "trip_receipt_unknown": return Problem.RECEIPT_UNKNOWN;
                case "not_found": return Problem.ENDPOINT_NOT_FOUND;
                default: break;
            }
        }
        return classify(status);
    }

    /**
     * Error codes the Connector itself emits (server/bridge.mjs and the
     * contract modules). Anything else in an {"error":...} body came
     * from something in front of the Connector, not from the ticket.
     */
    private static boolean recognisedErrorCode(String code) {
        return switch (code) {
            case "plan_trip_stopped", "plan_trip_unavailable",
                 "ovsa_plan_unavailable", "plan_trip_failed",
                 "connector_pipe_failed", "connector_not_accepting",
                 "connector_stopped", "map_draft_transport_unavailable",
                 "invalid_ovsa_reply", "invalid_plan_trip_proposal",
                 "invalid_map_draft_reply", "ovsa_reply_too_large",
                 "ovsa_timeout", "trip_receipt_cancelled",
                 "trip_receipt_unknown", "trip_receipt_already_finished",
                 "trip_request_mismatch", "trip_receipts_full",
                 "itinerary_busy", "not_found", "method_not_allowed",
                 "local_clients_only", "expected_json", "invalid_json",
                 "body_too_large", "request_too_large",
                 "invalid_trip_receipt", "invalid_trip_route_evidence",
                 "invalid_plan_trip_request", "invalid_plan_trip_places",
                 "invalid_locked_stops", "invalid_places",
                 "invalid_preferences", "draft_artifact_unavailable" -> true;
            default -> false;
        };
    }

    /**
     * Build the failure for a received HTTP error status, reading the
     * bounded {@code {"error":"code"}} body when present. A missing,
     * oversized or malformed body never masks the status itself: the
     * status fallback applies, so a terminal receipt stays terminal.
     */
    static Failure failure(HttpURLConnection connection, int status, long deadline, int readMs) {
        String code = null;
        boolean explicitError = false;
        try {
            InputStream in = connection.getErrorStream();
            if (in != null) {
                try (in) {
                    JSONTokener tokens = new JSONTokener(readResponse(in, connection, deadline, readMs, status));
                    Object root = tokens.nextValue();
                    if (root instanceof JSONObject object && tokens.nextClean() == 0
                            && object.opt("error") instanceof String value
                            && object.length() == 1 && value.matches("[a-z0-9_]{1,64}")
                            && recognisedErrorCode(value)) {
                        // Only a recognised Connector error code in the
                        // strict single-field shape is a definite ticket
                        // outcome. A temporary gateway in front of the
                        // Connector answers its own generic JSON error
                        // ({"error":"service_unavailable"}, extra fields,
                        // free text); that says nothing about the
                        // accepted receipt, so it must not end polling
                        // of the original receipt (#397) -- exactly like
                        // the bare gateway body of #151.
                        explicitError = true;
                        code = value;
                    }
                }
            }
        } catch (Exception unreadableErrorBody) {
            code = null;
            explicitError = false;
        }
        return new Failure(classify(status, code), status, explicitError,
            retryAfterMs(connection.getHeaderField("Retry-After"),
                connection.getHeaderFieldDate("Date", 0),
                System.currentTimeMillis()));
    }

    private static Plan parse(String json, Set<String> originalIds) throws JSONException, Failure {
        JSONTokener tokens = new JSONTokener(json);
        Object root = tokens.nextValue();
        if (!(root instanceof JSONObject) || tokens.nextClean() != 0) throw badPlan();
        JSONObject object = (JSONObject) root;
        fields(object, "stops", "legs", "tips");
        JSONArray stopsRaw = object.getJSONArray("stops");
        JSONArray legsRaw = object.getJSONArray("legs");
        JSONArray tipsRaw = object.getJSONArray("tips");
        if (stopsRaw.length() != 3 || legsRaw.length() != 2 || tipsRaw.length() < 1 || tipsRaw.length() > 5) {
            throw badPlan();
        }
        ArrayList<Stop> stops = new ArrayList<>();
        ArrayList<Leg> legs = new ArrayList<>();
        ArrayList<String> tips = new ArrayList<>();
        Set<String> unused = new HashSet<>(originalIds);
        for (int i = 0; i < stopsRaw.length(); i++) {
            JSONObject item = stopsRaw.getJSONObject(i);
            fields(item, "placeId", "arrival", "departure");
            String id = string(item.get("placeId"));
            String arrival = string(item.get("arrival"));
            String departure = string(item.get("departure"));
            if (!unused.remove(id) || minutes(arrival) >= minutes(departure)) throw badPlan();
            stops.add(new Stop(id, arrival, departure));
        }
        for (int i = 0; i < legsRaw.length(); i++) {
            JSONObject item = legsRaw.getJSONObject(i);
            fields(item, "fromPlaceId", "toPlaceId", "mode", "minutes");
            String from = string(item.get("fromPlaceId"));
            String to = string(item.get("toPlaceId"));
            Transport mode;
            switch (string(item.get("mode"))) {
                case "walk": mode = Transport.WALK; break;
                case "publicTransit": mode = Transport.PUBLIC_TRANSIT; break;
                case "taxi": mode = Transport.TAXI; break;
                default: throw badPlan();
            }
            Object value = item.get("minutes");
            // The next stop is same day, so larger numbers are not valid regardless of JSON number type.
            if (!(value instanceof Integer)) throw badPlan();
            int travelMinutes = (Integer) value;
            if (!from.equals(stops.get(i).placeId) || !to.equals(stops.get(i + 1).placeId)
                    || travelMinutes <= 0 || travelMinutes > minutes(stops.get(i + 1).arrival) - minutes(stops.get(i).departure)) {
                throw badPlan();
            }
            legs.add(new Leg(from, to, mode, travelMinutes));
        }
        for (int i = 0; i < tipsRaw.length(); i++) {
            String tip = string(tipsRaw.get(i));
            if (!text(tip, 180)) throw badPlan();
            tips.add(tip);
        }
        return new Plan(stops, legs, tips);
    }

    static void fields(JSONObject value, String... keys) throws Failure {
        if (value.length() != keys.length) throw badPlan();
        for (String key : keys) if (!value.has(key)) throw badPlan();
    }

    static String string(Object value) throws Failure {
        if (!(value instanceof String)) throw badPlan();
        return (String) value;
    }

    private static int minutes(String value) throws Failure {
        if (!CLOCK.matcher(value).matches()) throw badPlan();
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3));
    }

    static boolean text(String value, int max) {
        return text(value, max, false);
    }

    private static boolean text(String value, int max, boolean mapGoal) {
        // Mirror the backend's Unicode trim (#445): a name of only
        // full-width spaces is blank here too, not just ASCII-blank.
        if (value == null || value.length() > max || value.replaceAll(
                "[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+",
                "").isEmpty()) return false;
        return validCharacters(value, mapGoal);
    }

    // Match plan-trip-contract.mjs planningText (#789) without rewriting
    // the goal. Only map goals may contain line breaks and indentation.
    static boolean validCharacters(CharSequence value, boolean mapGoal) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (mapGoal && (c == '\r' || c == '\n' || c == '\t')) continue;
            if (c < 32 || c == 127) return false;
        }
        return true;
    }

    static Failure receiptWaitExpired() { return new Failure(Problem.TIMED_OUT, 0); }

    static Failure badPlan() { return new Failure(Problem.INVALID_REPLY, 200); }
}
