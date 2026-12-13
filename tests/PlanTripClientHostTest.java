package com.example.travelguide.itinerary;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Regression check for issue #100: a validated async (native ticket) draft
 * must keep the server-issued revision, or the conversation cannot offer
 * "在地图上编辑" before the first save. The revision is the exact value the
 * server validated, never a locally invented one.
 *
 * Regression check for issue #112: once the POST is accepted, one stalled
 * status GET (read timeout well inside the 315 s whole-request budget) must
 * not end the session. The client retries the GET on the original receipt,
 * never resends the POST, and still returns the final draft with its road.
 * A real terminal status (cancelled 410, failed 502) is not retried.
 *
 * Regression check for issue #151: the ticket is accepted (202), then the
 * first status GET meets a gateway that is briefly unavailable (503 with
 * Retry-After and no terminal JSON, likewise a bare 502/504). Polling must
 * continue on the original receipt within the whole-request budget -- one
 * POST, no second ticket -- and still return the draft once the gateway
 * recovers. A response carrying an explicit {"error":...} terminal body
 * (e.g. 502 plan_trip_failed) still ends the wait at once.
 *
 * Regression check for issue #169: scheme names are case-insensitive, so
 * a debug build accepts "HTTP://" / "HtTp://" local endpoints exactly like
 * "http://", while a release build still rejects every HTTP spelling,
 * uppercase "HTTPS://" constructs, and the local-host restriction for
 * debug HTTP is unchanged.
 *
 * Regression check for issue #168: the ticket is accepted (202), then a
 * status GET answers 202 again but only the first bytes of the waiting
 * body arrive. That unreadable "still awaiting" reply is not the ticket's
 * outcome: polling must continue on the original receipt within the
 * whole-request budget -- one POST, no second ticket -- and return the
 * draft once a complete reply arrives. A truncated 200 draft body is
 * different: incomplete content is never rendered and stays terminal.
 *
 * Regression check for issue #125: rotating while the plan-trip ticket is
 * still awaiting its reply destroys and recreates the Activity in the same
 * process. The retained request must keep polling the original receipt --
 * exactly one POST, same Authorization -- and deliver the final draft to
 * the recreated instance, including when recreation lands while the POST
 * response is still in flight.
 *
 * Regression check for issue #175: after rotation the recreated page's GET
 * can report "started" while the destroyed page's earlier GET is still in
 * flight; when that stale GET finally answers "created" it must not move
 * the shared stage backwards or be forwarded as progress. The stage only
 * advances, and polling continues on the original receipt.
 */
final class PlanTripClientHostTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryRoute selected = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));

        String revision = "123e4567-e89b-12d3-a456-426614174000";
        unicodeNoteLimits(revision, selected);
        var draft = PlanTripClient.parse(new JSONObject(response(revision)), selected);
        check(revision.equals(draft.revision()),
            "async draft keeps the server-validated revision for the edit entry");
        check(draft.route().stops().stream().map(stop -> stop.id).toList()
                .equals(List.of("B", "A", "C")),
            "async draft route keeps the server order");
        check(draft.legs().size() == 2 && draft.notes().equals(List.of("慢慢逛")),
            "async draft legs and notes survive parsing");

        // A revision the server did not issue in the expected shape is
        // rejected outright instead of being carried into the edit entry.
        boolean rejected = false;
        try {
            PlanTripClient.parse(new JSONObject(response("not-a-revision")), selected);
        } catch (Exception expected) {
            rejected = true;
        }
        check(rejected, "malformed revision is rejected, not edited against");

        // Issue #113: a place may legally be named like a suggestion or a
        // tip. Row kind must come from the draft structure (stop / leg /
        // note), never from the place name's prefix, so such stops stay
        // numbered while real transport suggestions and tips do not.
        var south = new ItineraryRoute.Stop("S", "建议从南门进", 120.12, 30.25);
        var meet = new ItineraryRoute.Stop("M", "提示：南门集合", 120.17, 30.26);
        var lake = new ItineraryRoute.Stop("L", "西湖南门", 120.22, 30.27);
        ItineraryRoute picked = ItineraryRoute.ordered(
            List.of(lake, meet, south), List.of("L", "M", "S"));
        var prefixed = PlanTripClient.parse(new JSONObject(prefixedResponse(revision)), picked);
        List<PlanRow> rows = prefixed.rows();
        check(rows.stream().map(PlanRow::kind).toList().equals(List.of(
                PlanRow.Kind.STOP, PlanRow.Kind.TIP, PlanRow.Kind.TRANSPORT,
                PlanRow.Kind.STOP, PlanRow.Kind.TRANSPORT,
                PlanRow.Kind.STOP, PlanRow.Kind.TIP)),
            "prefixed place names are stops; legs and notes keep their own kinds");
        check(rows.stream().filter(PlanRow::numbered).map(PlanRow::text).toList()
                .equals(List.of("建议从南门进", "提示：南门集合", "西湖南门")),
            "both prefixed stops are numbered in map order");
        check(rows.get(2).text().startsWith("建议") && !rows.get(2).numbered()
                && rows.get(1).text().startsWith("提示：") && !rows.get(1).numbered()
                && rows.get(6).text().startsWith("提示：") && !rows.get(6).numbered(),
            "real transport suggestions and tips stay unnumbered");
        // Kinds survive the saved-state round trip, names untouched.
        check(rows.stream().map(row -> PlanRow.decode(row.encode())).toList().equals(rows),
            "row kinds survive encode/decode for recreation");

        // Issue #214: a place named with a leading clock time is still
        // just a name. Only a stop that really carries an arrival time
        // (legacy text plan) may show a time badge; the badge must come
        // from the row structure, never from guessing at the name.
        check(rows.stream().allMatch(row -> row.time() == null),
            "map draft rows carry no invented arrival time");
        PlanRow timedName = PlanRow.stop("08:30 西湖晨跑");
        check(timedName.time() == null && timedName.text().equals("08:30 西湖晨跑"),
            "time-like place name stays whole with no badge");
        PlanRow timed = PlanRow.timedStop("09:00–10:30", "西湖");
        check("09:00–10:30".equals(timed.time()) && timed.text().equals("西湖"),
            "legacy timed stop keeps its real arrival window separate");
        check(PlanRow.decode(timedName.encode()).equals(timedName)
                && PlanRow.decode(timed.encode()).equals(timed),
            "badge presence survives encode/decode for recreation");

        // A lone prefixed stop still yields one numbered row.
        ItineraryRoute single = ItineraryRoute.ordered(List.of(meet), List.of("M"));
        var lone = PlanTripClient.parse(new JSONObject(singleResponse(revision)), single);
        check(lone.rows().size() == 1 && lone.rows().get(0).numbered()
                && lone.rows().get(0).text().equals("提示：南门集合"),
            "single prefixed stop is the one numbered row");

        // Issue #364: Retry-After delay-seconds and HTTP-date forms
        // (RFC 9110 §10.2.3) pace the same wait, capped at 15 s;
        // a past or unreadable date advertises no usable delay.
        long base = java.time.Instant.parse("2026-12-12T00:00:00Z").toEpochMilli();
        var httpDate = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME;
        String inSeven = httpDate.format(java.time.Instant.ofEpochMilli(base + 7_000)
            .atZone(java.time.ZoneOffset.UTC));
        check(PlanTripClient.retryAfterMs("7", 0, base) == 7_000,
            "Retry-After delay-seconds still honoured");
        // #799: both clients use decimal seconds, including leading zeros.
        check(PlanTripClient.retryAfterMs("005", 0, base) == 5_000
                && MapDraftWire.step("{\"state\":\"awaiting_reply\"}", 202,
                    "005", null, selected).waitMs == 5_000,
            "both map entries honour padded delay-seconds");
        check(PlanTripClient.retryAfterMs("0".repeat(80) + "5", 0, base) == 5_000
                && PlanTripClient.retryAfterMs("9".repeat(80), 0, base) == 15_000,
            "long delay-seconds respect the cap without overflowing");
        check(PlanTripClient.retryAfterMs("000", 0, base) == 0
                && PlanTripClient.retryAfterMs("999999x", 0, base) == 0
                && PlanTripClient.retryAfterMs("+005", 0, base) == 0,
            "zero and malformed values still advertise no usable delay");
        check(PlanTripClient.retryAfterMs(inSeven, 0, base) == 7_000,
            "Retry-After HTTP-date honoured like delay-seconds");
        check(PlanTripClient.retryAfterMs(inSeven, base, base + 60_000) == 7_000,
            "Retry-After HTTP-date measured from the response Date, not local clock skew");
        check(PlanTripClient.retryAfterMs("Saturday, 12-Dec-26 00:00:07 GMT", 0, base) == 7_000,
            "Retry-After RFC 850 date honoured");
        check(PlanTripClient.retryAfterMs("Sat Dec 12 00:00:07 2026", 0, base) == 7_000,
            "Retry-After asctime date honoured");
        String inSixty = httpDate.format(java.time.Instant.ofEpochMilli(base + 60_000)
            .atZone(java.time.ZoneOffset.UTC));
        check(PlanTripClient.retryAfterMs(inSixty, 0, base) == 15_000,
            "Retry-After HTTP-date capped at 15 seconds");
        check(PlanTripClient.retryAfterMs("60", 0, base) == 15_000,
            "Retry-After delay-seconds capped at 15 seconds");
        String past = httpDate.format(java.time.Instant.ofEpochMilli(base - 7_000)
            .atZone(java.time.ZoneOffset.UTC));
        check(PlanTripClient.retryAfterMs(past, 0, base) == 0,
            "past Retry-After HTTP-date advertises no delay");
        check(PlanTripClient.retryAfterMs("soon", 0, base) == 0
                && PlanTripClient.retryAfterMs("0", 0, base) == 0
                && PlanTripClient.retryAfterMs(null, 0, base) == 0,
            "unusable Retry-After values advertise no delay");
        // The map-draft 202 wait reads the same header the same way.
        String soonDate = httpDate.format(java.time.ZonedDateTime.now(
            java.time.ZoneOffset.UTC).plusSeconds(7));
        int mapWait = MapDraftWire.step("{\"state\":\"awaiting_reply\"}", 202,
            soonDate, null, selected).waitMs;
        check(mapWait > 5_000 && mapWait <= 7_000,
            "map-draft Retry-After HTTP-date honoured, wait was " + mapWait + " ms");

        completedSubmitUsesValidatedDraft();
        endpointSchemeCaseIsIgnored();
        stalledPollRecoversOnOriginalReceipt();
        gateway503RecoversOnOriginalReceipt();
        status429RecoversOnOriginalReceipt();
        explicitTerminalCodeOn429IsTerminal();
        awaiting202RetryAfterIsHonoured();
        recreationDuring202WaitKeepsRetryAfter();
        firstAccepted202RetryAfterPacesFirstPoll();
        gateway503HttpDateRetryAfterIsHonoured();
        gatewayTransientWithoutErrorBodyRecovers(502);
        gatewayTransientWithoutErrorBodyRecovers(504);
        explicitErrorBodyOn503IsTerminal();
        genericGatewayJson503RecoversOnOriginalReceipt();
        genericGatewayJsonSubmitPollsOriginalReceipt();
        truncated202WaitingBodyRecoversOnOriginalReceipt(false);
        truncated202WaitingBodyRecoversOnOriginalReceipt(true);
        accepted202WithNonconformingBodyPollsOriginalReceipt();
        startedProgressSurvivesNonconforming202Body();
        stalled202BodyKeepsRetryAfter(true);
        stalled202BodyKeepsRetryAfter(false);
        truncated200DraftBodyIsTerminal();
        latin1Terminal200IsInvalidReplyNotTransient();
        terminalStatusIsNotRetried(410);
        terminalStatusIsNotRetried(502);
        // Issue #126: terminal 502s are classified by the server's error
        // code, not lumped together as a damaged reply. An owner stop and
        // an explicit "cannot plan" are not INVALID_REPLY; a damaged reply
        // still is; a native final failure is temporarily unavailable.
        terminalCodeClassifies("plan_trip_stopped", OvsaClient.Problem.STOPPED);
        terminalCodeClassifies("plan_trip_unavailable", OvsaClient.Problem.PLAN_UNAVAILABLE);
        terminalCodeClassifies("ovsa_reply_too_large", OvsaClient.Problem.INVALID_REPLY);
        terminalCodeClassifies("invalid_ovsa_reply", OvsaClient.Problem.INVALID_REPLY);
        terminalCodeClassifies("plan_trip_failed", OvsaClient.Problem.UNAVAILABLE);
        terminalCodeClassifies("connector_pipe_failed", OvsaClient.Problem.UNAVAILABLE);
        // A recognised Connector code with no specific classification
        // keeps the status fallback and stays terminal. An unrecognised
        // code is a gateway's generic JSON, not a ticket outcome, and
        // is retried instead (#397, covered above).
        terminalCodeClassifies("connector_not_accepting", OvsaClient.Problem.INVALID_REPLY);
        stalledPostRecoversOnOriginalReceipt();
        droppedPostRecoversOnOriginalReceipt();
        explicitSubmitRejectionIsNotPolled();
        bareGatewaySubmitPollsOriginalReceipt(502);
        bareGatewaySubmitPollsOriginalReceipt(503);
        bareGatewaySubmitPollsOriginalReceipt(504);
        explicitGatewaySubmitRejectionIsNotPolled();
        bareClientErrorSubmitIsNotPolled();
        submit404IsMissingEndpointNotMissingReceipt();
        poll404ReceiptUnknownStaysReceiptUnknown();
        stalledPostUnknownReceiptIsNotClaimedAccepted();
        rotationResumesOriginalReceipt();
        recreationDuringSubmitDoesNotResendPost();
        lateCreatedDoesNotRegressStartedStage();
        stageAdvanceReachesObservingPage();
        validDraftWinsOverlappingPoll(false);
        validDraftWinsOverlappingPoll(true);

        System.out.println("PASS_PLAN_TRIP_CLIENT " + assertions + " assertions");
    }

    // #788: an intermediary retry with the same receipt can return the
    // completed draft directly on POST. Check the GET rules apply here too.
    private static void completedSubmitUsesValidatedDraft() throws Exception {
        String valid = roadDraft();
        for (String body : List.of(valid, valid.replace("甲测试点", "其他地点"),
                valid.replace("120.12", "120.13"), valid.substring(0, 40))) {
            AtomicInteger posts = new AtomicInteger(), gets = new AtomicInteger();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) posts.incrementAndGet();
                else gets.incrementAndGet();
                reply(exchange, 200, body);
            });
            try {
                var client = new PlanTripClient(endpoint(server), true);
                var trip = new AsyncPlanTrip(twoStops(), "慢慢逛");
                if (body.equals(valid)) {
                    var draft = trip.await(client, () -> true, stage -> { });
                    check(draft.revision().equals("123e4567-e89b-12d3-a456-426614174000")
                            && draft.legs().get(0).road().seconds() == 600,
                        "issue 788: same-receipt POST keeps the draft revision and road");
                    check(trip.await(client, () -> true, stage -> { }) == draft,
                        "issue 788: a recreated owner receives the same completed draft");
                } else {
                    try {
                        trip.await(client, () -> true, stage -> { });
                        throw new AssertionError("issue 788: invalid POST draft was accepted");
                    } catch (OvsaClient.Failure bad) {
                        check(bad.problem == OvsaClient.Problem.INVALID_REPLY && bad.status == 200,
                            "issue 788: mismatched or damaged drafts fail like a terminal GET");
                    }
                }
                check(posts.get() == 1 && gets.get() == 0,
                    "issue 788: terminal POST is neither resubmitted nor polled");
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #169: "HTTP://" / "HtTp://" to a local host in a debug build
     *  must submit and poll like "http://", not be rejected as an invalid
     *  endpoint before any request. Release still requires HTTPS under
     *  every HTTP spelling, uppercase HTTPS constructs, and debug HTTP
     *  stays local-only. */
    private static void endpointSchemeCaseIsIgnored() throws Exception {
        for (String scheme : List.of("HTTP", "HtTp")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else {
                    gets.incrementAndGet();
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                String url = scheme + "://127.0.0.1:"
                    + server.getAddress().getPort() + "/api/plan-trip";
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(url, true), () -> true, stage -> { });
                check(posts.get() == 1 && gets.get() == 1,
                    scheme + ":// local debug endpoint submits and polls once, got POST "
                        + posts.get() + " GET " + gets.get());
                check(draft.route().stops().size() == 2,
                    scheme + ":// local debug endpoint returns the draft");
            } finally {
                server.stop(0);
            }
        }
        for (String scheme : List.of("http", "HTTP", "HtTp")) {
            check(rejected(scheme + "://127.0.0.1:9096/api/plan-trip", false),
                "release build rejects " + scheme + ":// local endpoint");
        }
        check(!rejected("HTTPS://example.com/api/plan-trip", false),
            "release build accepts uppercase HTTPS://");
        check(!rejected("HTTP://localhost:9096/api/plan-trip", true),
            "debug build accepts HTTP://localhost");
        check(rejected("HTTP://192.168.1.2:9096/api/plan-trip", true),
            "debug HTTP:// stays local-only (LAN host rejected)");
        check(rejected("HtTp://example.com/api/plan-trip", true),
            "debug HtTp:// stays local-only (public host rejected)");
    }

    private static boolean rejected(String endpoint, boolean debug) {
        try {
            new PlanTripClient(endpoint, debug);
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    /** Issue #112: first status GET stalls past the 6 s read timeout; the
     *  retry on the same receipt must fetch the final draft and its road. */
    private static void stalledPollRecoversOnOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                // Partial 202 body, then stall past the client's 6 s read timeout.
                byte[] partial = "{\"state\":\"awaiting".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, partial.length + 32);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().flush();
                Thread.sleep(8_000);
                exchange.close();
            } else {
                // Record only: asserting on a server thread could not fail the
                // test cleanly, it would just break this response.
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1, "the POST is submitted exactly once");
            check(gets.get() == 2, "the stalled GET is retried once, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "polling uses the submitted receipt");
            check(draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "recovered draft keeps both stops");
            var road = draft.legs().get(0).road();
            check(road != null && road.seconds() == 600
                    && road.lines().size() == 2
                    && road.lines().get(0).size() == 2
                    && road.lines().get(1).size() == 2,
                "recovered draft keeps the complete multipart road");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #151: POST accepted, first GET gets a gateway 503 with
     *  Retry-After and no terminal JSON. The same receipt must be polled
     *  again (after the advertised delay) and return the draft; the POST
     *  is never resent. */
    private static void gateway503RecoversOnOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        AtomicReference<Long> firstGetAt = new AtomicReference<>();
        AtomicReference<Long> secondGetAt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                firstGetAt.set(System.nanoTime());
                // Gateway briefly unavailable: no terminal JSON at all.
                byte[] body = "<html><body>Service Unavailable</body></html>"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/html");
                exchange.getResponseHeaders().set("Retry-After", "3");
                exchange.sendResponseHeaders(503, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                secondGetAt.set(System.nanoTime());
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1, "gateway 503 does not resend the POST");
            check(gets.get() == 2, "gateway 503 is retried once, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the retry after a gateway 503 uses the submitted receipt");
            check(draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "draft recovered after a gateway 503 keeps both stops");
            check(draft.legs().get(0).road() != null
                    && draft.legs().get(0).road().seconds() == 600,
                "draft recovered after a gateway 503 keeps the road");
            long gapMs = (secondGetAt.get() - firstGetAt.get()) / 1_000_000L;
            check(gapMs >= 2_500,
                "Retry-After is honoured before repolling, gap was " + gapMs + " ms");
        } finally {
            server.stop(0);
        }
    }


    /** Issue #456: a still-processing status reply (202) carrying
     *  Retry-After: 4 must pace the next poll of the same receipt by
     *  that hint, like a bare gateway 503 does, instead of the
     *  default two-second pause. The POST is never resent. */
    private static void awaiting202RetryAfterIsHonoured() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        AtomicReference<Long> firstGetAt = new AtomicReference<>();
        AtomicReference<Long> secondGetAt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                firstGetAt.set(System.nanoTime());
                exchange.getResponseHeaders().set("Retry-After", "4");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                secondGetAt.set(System.nanoTime());
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1, "202 Retry-After does not resend the POST");
            check(gets.get() == 2, "202 Retry-After is repolled once, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the repoll after a 202 uses the submitted receipt");
            check(draft.route().stops().size() == 2,
                "draft recovered after a 202 Retry-After keeps both stops");
            long gapMs = (secondGetAt.get() - firstGetAt.get()) / 1_000_000L;
            check(gapMs >= 3_500,
                "202 Retry-After is honoured before repolling, gap was " + gapMs + " ms");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #703: the first status GET answers a complete 202 with
     *  Retry-After: 3; rotating during that wait recreates the page,
     *  which resumes the same ticket. The recreated owner must wait
     *  out the remainder of that hint instead of querying at once --
     *  one POST, two GETs, same receipt, draft still delivered. */
    private static void recreationDuring202WaitKeepsRetryAfter()
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<Long> firstGetAt = new AtomicReference<>();
        AtomicReference<Long> secondGetAt = new AtomicReference<>();
        CountDownLatch firstGet = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                firstGetAt.set(System.nanoTime());
                firstGet.countDown();
                exchange.getResponseHeaders().set("Retry-After", "3");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                secondGetAt.set(System.nanoTime());
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            AsyncPlanTrip trip = new AsyncPlanTrip(twoStops(), "慢慢逛");
            PlanTripClient client = new PlanTripClient(endpoint(server), true);
            AtomicBoolean firstPageAlive = new AtomicBoolean(true);
            AtomicReference<Throwable> firstPageFailure = new AtomicReference<>();
            Thread firstPage = new Thread(() -> {
                try {
                    trip.await(client, firstPageAlive::get, stage -> { });
                } catch (Throwable failure) {
                    firstPageFailure.set(failure);
                }
            });
            firstPage.start();
            check(firstGet.await(10, TimeUnit.SECONDS),
                "issue 703: first status GET went out");
            Thread.sleep(250);
            // Rotation: the old page is destroyed, the new page resumes
            // the same ticket 250 ms into the 3 s wait.
            firstPageAlive.set(false);
            var draft = trip.await(client, () -> true, stage -> { });
            firstPage.join(10_000);
            check(firstPageFailure.get() == null,
                "issue 703: destroyed page ends quietly, got "
                    + firstPageFailure.get());
            check(posts.get() == 1 && gets.get() == 2,
                "issue 703: recreation polls the same receipt once more, "
                    + "POST once, got POST " + posts.get()
                    + " GET " + gets.get());
            check(draft != null && draft.route().stops().size() == 2,
                "issue 703: recreated page still receives the draft");
            long gapMs = (secondGetAt.get() - firstGetAt.get()) / 1_000_000L;
            check(gapMs >= 2_500,
                "issue 703: recreated page waits out the 202 Retry-After "
                    + "remainder, gap was " + gapMs + " ms");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #662: the first POST's 202 acceptance may itself carry
     *  Retry-After (here 5 s). The first status GET on that receipt
     *  must wait the advertised delay, not the default two seconds --
     *  a gateway that only paces the first query would otherwise be
     *  asked early. Without the hint the default pause is kept, and
     *  the POST is never resent either way. */
    private static void firstAccepted202RetryAfterPacesFirstPoll()
            throws Exception {
        for (boolean hinted : List.of(true, false)) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            AtomicReference<String> submittedReceipt = new AtomicReference<>();
            AtomicReference<String> polledReceipt = new AtomicReference<>();
            AtomicReference<Long> acceptedAt = new AtomicReference<>();
            AtomicReference<Long> firstGetAt = new AtomicReference<>();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    submittedReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    acceptedAt.set(System.nanoTime());
                    if (hinted)
                        exchange.getResponseHeaders().set("Retry-After", "005"); // #799
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else {
                    gets.incrementAndGet();
                    polledReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    firstGetAt.set(System.nanoTime());
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(endpoint(server), true),
                        () -> true, stage -> { });
                check(posts.get() == 1 && gets.get() == 1,
                    "issue 662: first-202 Retry-After (hinted=" + hinted
                        + ") polls once, POST once, got POST " + posts.get()
                        + " GET " + gets.get());
                check(submittedReceipt.get() != null
                        && submittedReceipt.get().equals(polledReceipt.get()),
                    "issue 662: the first GET uses the submitted receipt");
                check(draft.route().stops().size() == 2,
                    "issue 662: draft recovered after the paced first poll");
                long gapMs = (firstGetAt.get() - acceptedAt.get()) / 1_000_000L;
                if (hinted) {
                    check(gapMs >= 4_500,
                        "issues 662, 799: first 202 Retry-After: 005 honoured before "
                            + "the first GET, gap was " + gapMs + " ms");
                } else {
                    check(gapMs >= 1_500 && gapMs < 4_500,
                        "issue 662: no hint keeps the default pause before "
                            + "the first GET, gap was " + gapMs + " ms");
                }
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #364: Retry-After may be an HTTP-date (RFC 9110
     *  §10.2.3), not only delay-seconds. A gateway date about four
     *  seconds out must pace the repoll like the numeric form, not
     *  fall back to the default two-second pause. */
    private static void gateway503HttpDateRetryAfterIsHonoured() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<Long> firstGetAt = new AtomicReference<>();
        AtomicReference<Long> secondGetAt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                firstGetAt.set(System.nanoTime());
                byte[] body = "Service Unavailable".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.getResponseHeaders().set("Retry-After",
                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
                        java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(4)));
                exchange.sendResponseHeaders(503, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                secondGetAt.set(System.nanoTime());
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1 && gets.get() == 2,
                "HTTP-date Retry-After retries the same receipt once, POST once");
            check(draft.route().stops().size() == 2,
                "draft recovered after an HTTP-date Retry-After");
            long gapMs = (secondGetAt.get() - firstGetAt.get()) / 1_000_000L;
            check(gapMs >= 3_000,
                "HTTP-date Retry-After is honoured before repolling, gap was " + gapMs + " ms");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #151: a bare gateway 502/504 (no {"error":...} terminal
     *  body) is likewise transient, unlike the Connector's explicit
     *  502 plan_trip_failed below. */
    private static void gatewayTransientWithoutErrorBodyRecovers(int gateway)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                byte[] body = "Bad Gateway".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(gateway, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1 && gets.get() == 2,
                "bare gateway " + gateway + " is retried on the same receipt, POST once");
            check(draft.route().stops().size() == 2,
                "draft recovered after a bare gateway " + gateway);
        } finally {
            server.stop(0);
        }
    }

    /** Issue #151: the status alone does not make a response transient.
     *  A 503 carrying an explicit {"error":...} terminal body is a
     *  definite answer and ends the wait without a retry. */
    private static void explicitErrorBodyOn503IsTerminal() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 503, "{\"error\":\"plan_trip_failed\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 503
                    && failure.problem == OvsaClient.Problem.UNAVAILABLE,
                "explicit error body on 503 surfaces as a terminal failure");
            check(posts.get() == 1 && gets.get() == 1,
                "explicit error body on 503 is not retried and the POST is not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #397: a temporary gateway in front of the Connector can
     *  answer its own generic JSON error ({"error":"service_unavailable"},
     *  extra fields, free text) on the status GET. That is not a
     *  Connector ticket outcome: polling the original receipt must
     *  continue within the budget and return the draft once the gateway
     *  recovers, with no second POST. Only a recognised Connector code
     *  (plan_trip_failed above) ends the wait. */
    private static void genericGatewayJson503RecoversOnOriginalReceipt() throws Exception {
        for (String body : List.of(
                "{\"error\":\"service_unavailable\"}",
                "{\"error\":\"upstream_error\",\"message\":\"try again\"}",
                "{\"error\":\"Service Unavailable\"}")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else if (gets.incrementAndGet() == 1) {
                    reply(exchange, 503, body);
                } else {
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
                check(posts.get() == 1 && gets.get() == 2,
                    "generic gateway JSON 503 " + body + " is retried on the same receipt, POST once");
                check(draft.route().stops().size() == 2,
                    "draft recovered after generic gateway JSON 503 " + body);
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #397 (submit side): the same generic gateway JSON on the
     *  POST does not prove the Connector refused the ticket, so the
     *  original receipt is polled instead of reporting a rejection. */
    private static void genericGatewayJsonSubmitPollsOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 503, "{\"error\":\"service_unavailable\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1 && gets.get() == 1,
                "generic gateway JSON on submit polls the original receipt, POST once");
            check(draft.route().stops().size() == 2,
                "draft recovered after generic gateway JSON on submit");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #168: POST accepted, first GET answers 202 but only the
     *  first 10 bytes of {"state":"awaiting_reply"} arrive -- either as a
     *  complete short HTTP response ({@code midStream == false}) or cut
     *  off under the original Content-Length. The accepted ticket is
     *  still being worked on, so the same receipt must be polled again
     *  and return the draft; the POST is never resent. */
    private static void truncated202WaitingBodyRecoversOnOriginalReceipt(boolean midStream)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] full = "{\"state\":\"awaiting_reply\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, midStream ? full.length : 10);
                exchange.getResponseBody().write(full, 0, 10);
                exchange.getResponseBody().flush();
                exchange.close();
            } else {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            String variant = midStream ? "mid-stream" : "complete-short";
            check(posts.get() == 1,
                "truncated 202 (" + variant + ") does not resend the POST");
            check(gets.get() == 2,
                "truncated 202 (" + variant + ") is repolled once, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the repoll after a truncated 202 (" + variant + ") uses the submitted receipt");
            check(draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "draft recovered after a truncated 202 (" + variant + ") keeps both stops");
            check(draft.legs().get(0).road() != null
                    && draft.legs().get(0).road().seconds() == 600,
                "draft recovered after a truncated 202 (" + variant + ") keeps the road");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #661: the first POST already answered 202, so the ticket
     *  was accepted even when the waiting body does not match the
     *  strict shape -- an extra queue note from a wrapper, or a state
     *  wording this client does not know. That must not become a
     *  terminal INVALID_REPLY that drops the receipt without one
     *  status query (a truncated body already recovers, #124/#168):
     *  poll the original receipt within the budget, never resend. */
    private static void accepted202WithNonconformingBodyPollsOriginalReceipt()
            throws Exception {
        for (String body : List.of(
                "{\"state\":\"awaiting_reply\",\"queue\":\"排队中\"}",
                "{\"state\":\"queued\"}")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            AtomicReference<String> submittedReceipt = new AtomicReference<>();
            AtomicReference<String> polledReceipt = new AtomicReference<>();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    submittedReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    reply(exchange, 202, body);
                } else {
                    gets.incrementAndGet();
                    polledReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(endpoint(server), true),
                        () -> true, stage -> { });
                check(posts.get() == 1 && gets.get() == 1,
                    "issue 661: nonconforming 202 body " + body
                        + " polls the original receipt once, POST once, got POST "
                        + posts.get() + " GET " + gets.get());
                check(submittedReceipt.get() != null
                        && submittedReceipt.get().equals(polledReceipt.get()),
                    "issue 661: the GET after a nonconforming 202 uses the submitted receipt");
                check(draft.route().stops().size() == 2
                        && draft.legs().get(0).road() != null,
                    "issue 661: draft recovered after a nonconforming 202 body " + body);
            } finally {
                server.stop(0);
            }
        }
    }


    /** Issue #835: the destroyed page's in-flight GET brings back
     *  "t3 started" after the recreated page snapshotted "t3
     *  created". The advance must reach the page now observing the
     *  receipt, not only the querying owner's callback, with no
     *  extra query; a later observer replays the current stage. */
    private static void stageAdvanceReachesObservingPage() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                exchange.getResponseHeaders()
                    .set("X-Travel-Native-Task", "t3 created");
                exchange.getResponseHeaders().set("Retry-After", "1");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                exchange.getResponseHeaders()
                    .set("X-Travel-Native-Task", "t3 started");
                exchange.getResponseHeaders().set("Retry-After", "1");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var trip = new AsyncPlanTrip(twoStops(), "慢慢逛");
            List<String> observingPage = new CopyOnWriteArrayList<>();
            List<String> queryingOwner = new CopyOnWriteArrayList<>();
            java.util.function.Consumer<String> observer = observingPage::add;
            trip.observeStage(observer);
            var draft = trip.await(new PlanTripClient(endpoint(server), true),
                () -> true, queryingOwner::add);
            check(observingPage.equals(List.of("t3 created", "t3 started")),
                "issue 835: observing page receives created then started, got "
                    + observingPage);
            check(queryingOwner.isEmpty(),
                "issue 835: advance is not stranded on the querying owner, got "
                    + queryingOwner);
            check(posts.get() == 1 && gets.get() == 2
                    && draft.route().stops().size() == 2,
                "issue 835: one POST, two GETs, draft delivered");
            List<String> replayed = new CopyOnWriteArrayList<>();
            trip.observeStage(replayed::add);
            check(replayed.equals(List.of("t3 started")),
                "issue 835: a new observer replays the current stage, got "
                    + replayed);
            trip.clearStageListener(observer);
        } finally {
            server.stop(0);
        }
    }

    /** Issue #682: a status GET answers 202 with a valid
     *  "t42 started" progress header but a waiting body carrying an
     *  extra queue-note field. The body grace (#168/#661) kept
     *  polling, yet the started stage never reached the page --
     *  progress was read only after the strict body check passed,
     *  so the chat sat on "created" until the draft landed. A
     *  valid progress header on a 202 must be delivered (with its
     *  Retry-After pacing) even when the waiting body cannot be
     *  interpreted; a malformed header is still not trusted, and
     *  the POST is never resent. */
    private static void startedProgressSurvivesNonconforming202Body()
            throws Exception {
        for (String startedHeader : List.of("t42 started", "t42 bogus")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            List<Long> getTimes = new CopyOnWriteArrayList<>();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    exchange.getResponseHeaders()
                        .set("X-Travel-Native-Task", "t42 created");
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else if (gets.incrementAndGet() == 1) {
                    getTimes.add(System.nanoTime());
                    exchange.getResponseHeaders()
                        .set("X-Travel-Native-Task", startedHeader);
                    exchange.getResponseHeaders().set("Retry-After", "3");
                    reply(exchange, 202,
                        "{\"state\":\"awaiting_reply\",\"queue\":\"排队中\"}");
                } else {
                    getTimes.add(System.nanoTime());
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                List<String> progress = new CopyOnWriteArrayList<>();
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(endpoint(server), true),
                        () -> true, progress::add);
                check(posts.get() == 1 && gets.get() == 2,
                    "issue 682: one POST, two GETs on the original "
                        + "receipt, got POST " + posts.get()
                        + " GET " + gets.get());
                List<String> expected = "t42 started".equals(startedHeader)
                    ? List.of("t42 created", "t42 started")
                    : List.of("t42 created");
                check(progress.equals(expected),
                    "issue 682: progress header " + startedHeader
                        + " with a nonconforming 202 body delivers "
                        + expected + ", got " + progress);
                long gapMs = (getTimes.get(1) - getTimes.get(0)) / 1_000_000;
                check(gapMs >= 2_800,
                    "issue 682: the 202 Retry-After pacing is kept "
                        + "with the progress, gap was " + gapMs + " ms");
                check(draft.route().stops().size() == 2,
                    "issue 682: draft still delivered after the "
                        + "nonconforming 202");
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #168 guard: only the 202 waiting body gets this grace. A
     *  truncated 200 draft body is incomplete content: it must surface
     *  as INVALID_REPLY at once, never be rendered or repolled into a
     *  draft. */
    private static void truncated200DraftBodyIsTerminal() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft().substring(0, 40));
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.problem == OvsaClient.Problem.INVALID_REPLY,
                "truncated 200 draft body surfaces as INVALID_REPLY");
            check(posts.get() == 1 && gets.get() == 1,
                "truncated 200 draft body is not repolled and the POST is not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #112: a terminal receipt status ends the session at once;
     *  it is never mistaken for a transient network fault worth retrying. */
    private static void terminalStatusIsNotRetried(int terminal) throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                // A recognised Connector terminal code (#397): an
                // unrecognised code would be a gateway's generic JSON
                // and would be retried instead of ending the wait.
                reply(exchange, terminal, terminal == 410
                    ? "{\"error\":\"trip_receipt_cancelled\"}"
                    : "{\"error\":\"plan_trip_failed\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == terminal,
                "terminal " + terminal + " surfaces as a failure");
            check(posts.get() == 1 && gets.get() == 1,
                "terminal " + terminal + " is not retried and the POST is not resent");
        } finally {
            server.stop(0);
        }
    }


    /** Issue #615: rotation leaves the destroyed page's GET in flight
     *  while the recreated page polls the same receipt. The old GET
     *  returns a complete valid draft first; the new GET then returns
     *  a corrupt HTTP 200. One receipt has one terminal outcome: the
     *  validated draft must reach the recreated page, the later
     *  INVALID_REPLY must not overwrite it, and no second POST is
     *  sent to recover. A lone corrupt reply stays terminal (covered
     *  by truncated200DraftBodyIsTerminal).
     *  #811 reverses the order: a 202 reaches the recreated page
     *  first. Its Retry-After must not delay an already validated draft. */
    private static void validDraftWinsOverlappingPoll(boolean waiting) throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        CountDownLatch firstGetArrived = new CountDownLatch(1);
        CountDownLatch secondGetArrived = new CountDownLatch(1);
        CountDownLatch enteredRetry = new CountDownLatch(1);
        CountDownLatch releaseFirstGet = new CountDownLatch(1);
        CountDownLatch releaseSecondGet = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                // Bare gateway 503: submission outcome uncertain, so
                // the first owner polls the receipt at once (#124)
                // and its GET is the one in flight at rotation.
                reply(exchange, 503, "gateway unavailable");
            } else if (gets.incrementAndGet() == 1) {
                firstGetArrived.countDown();
                releaseFirstGet.await(10, TimeUnit.SECONDS);
                reply(exchange, 200, roadDraft());
            } else {
                secondGetArrived.countDown();
                if (waiting) {
                    exchange.getResponseHeaders().set("Retry-After", "15");
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else {
                    releaseSecondGet.await(10, TimeUnit.SECONDS);
                    reply(exchange, 200, roadDraft().substring(0, 40));
                }
            }
        });
        try {
            AsyncPlanTrip request = new AsyncPlanTrip(twoStops(), "慢慢逛");
            PlanTripClient client = new PlanTripClient(endpoint(server), true);
            AtomicReference<PlanTripClient.Draft> oldDraft = new AtomicReference<>();
            AtomicReference<Throwable> oldFailure = new AtomicReference<>();
            Thread oldOwner = new Thread(() -> {
                try {
                    oldDraft.set(request.await(client, () -> true, stage -> { }));
                } catch (Throwable failure) {
                    oldFailure.set(failure);
                }
            });
            oldOwner.start();
            check(firstGetArrived.await(10, TimeUnit.SECONDS),
                "old owner's GET is in flight before rotation");
            AtomicReference<PlanTripClient.Draft> newDraft = new AtomicReference<>();
            AtomicReference<Throwable> newFailure = new AtomicReference<>();
            Thread newOwner = new Thread(() -> {
                try {
                    newDraft.set(request.await(client, () -> {
                        // First activity check after the second GET: the 202
                        // has been processed, before the next poll is allowed.
                        if (secondGetArrived.getCount() == 0) enteredRetry.countDown();
                        return true;
                    }, stage -> { }));
                } catch (Throwable failure) {
                    newFailure.set(failure);
                }
            });
            newOwner.start();
            check(secondGetArrived.await(10, TimeUnit.SECONDS),
                "recreated owner's GET polls the same receipt");
            if (waiting) check(enteredRetry.await(5, TimeUnit.SECONDS),
                "issue 811: resumed owner enters the advertised wait");
            releaseFirstGet.countDown();
            oldOwner.join(10_000);
            check(oldFailure.get() == null && oldDraft.get() != null,
                "old owner received the valid draft, failure=" + oldFailure.get());
            releaseSecondGet.countDown();
            newOwner.join(waiting ? 3_000 : 10_000);
            if (newOwner.isAlive()) {
                newOwner.interrupt();
                throw new AssertionError("validated draft still blocked by the other GET");
            }
            check(newFailure.get() == null && newDraft.get() == oldDraft.get(),
                "both owners receive one validated draft, failure="
                    + newFailure.get());
            check(newDraft.get() != null
                    && newDraft.get().route().stops().stream()
                        .map(stop -> stop.id).toList().equals(List.of("A", "B")),
                "recreated page receives the already-validated draft");
            check(posts.get() == 1 && gets.get() == 2,
                "one POST and two GETs, no recovery resubmission, posts="
                    + posts.get() + " gets=" + gets.get());
            var again = request.await(client, () -> true, stage -> { });
            check(again == newDraft.get() && gets.get() == 2,
                "the same terminal draft is served without another GET");
        } finally {
            releaseFirstGet.countDown();
            releaseSecondGet.countDown();
            server.stop(0);
        }
    }

    /** Issue #125: POST accepted, first GET still 202, then the owning
     *  Activity is destroyed for rotation. The recreated instance resumes
     *  the retained request: no second POST, same receipt, draft delivered. */
    private static void rotationResumesOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().set("X-Travel-Native-Task", "t7 started");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var client = new PlanTripClient(endpoint(server), true);
            AsyncPlanTrip request = new AsyncPlanTrip(twoStops(), "慢慢逛");
            AtomicBoolean alive = new AtomicBoolean(true);
            AtomicReference<PlanTripClient.Draft> delivered = new AtomicReference<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread polling = new Thread(() -> {
                try {
                    delivered.set(request.await(client, alive::get, stage -> { }));
                } catch (Throwable error) {
                    failure.set(error);
                }
            });
            polling.start();
            long waitDeadline = System.currentTimeMillis() + 10_000;
            while (gets.get() < 1 && System.currentTimeMillis() < waitDeadline) Thread.sleep(25);
            check(posts.get() == 1 && gets.get() >= 1,
                "ticket submitted once and polling before rotation");

            // Rotation destroys the owner; its polling winds down undelivered.
            alive.set(false);
            polling.join(5_000);
            check(!polling.isAlive(), "polling stops after the owner is destroyed");
            check(failure.get() == null, "stopping for rotation is not an error: " + failure.get());
            check(delivered.get() == null, "no draft is delivered to the destroyed owner");
            check("t7 started".equals(request.stage()),
                "the retained request keeps the last task stage for the recreated page");

            // The recreated Activity resumes the same retained request.
            var draft = request.await(client, () -> true, stage -> { });
            check(posts.get() == 1, "rotation does not resend the POST, got " + posts.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the recreated instance polls the original receipt");
            check(draft != null && draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "the recreated instance receives the final draft");
            check(draft.legs().get(0).road() != null
                    && draft.legs().get(0).road().seconds() == 600,
                "the recreated instance receives the draft road");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #125: recreation lands while the POST response is still in
     *  flight. The recreated instance must wait for that submission and
     *  poll its receipt instead of submitting a second ticket. */
    private static void recreationDuringSubmitDoesNotResendPost() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                Thread.sleep(1_500);
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var client = new PlanTripClient(endpoint(server), true);
            AsyncPlanTrip request = new AsyncPlanTrip(twoStops(), "慢慢逛");
            AtomicBoolean alive = new AtomicBoolean(true);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread first = new Thread(() -> {
                try {
                    request.await(client, alive::get, stage -> { });
                } catch (Throwable error) {
                    failure.set(error);
                }
            });
            first.start();
            long waitDeadline = System.currentTimeMillis() + 10_000;
            while (posts.get() < 1 && System.currentTimeMillis() < waitDeadline) Thread.sleep(25);
            check(posts.get() == 1, "the POST is in flight before recreation");
            alive.set(false);
            var draft = request.await(client, () -> true, stage -> { });
            first.join(5_000);
            check(failure.get() == null, "the destroyed owner ends cleanly: " + failure.get());
            check(posts.get() == 1,
                "recreation during submit does not resend the POST, got " + posts.get());
            check(gets.get() >= 1 && draft != null
                    && draft.route().stops().size() == 2,
                "the recreated instance polls the in-flight ticket to its draft");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #175: the destroyed page's status GET is still in flight when
     *  rotation recreates the page; the recreated page's GET reports
     *  "t1 started" first, then the stale GET finally answers
     *  "t1 created". The shared stage must stay at "t1 started", the stale
     *  stage must not be forwarded as progress, and the original receipt
     *  is still polled to its draft with exactly one POST. */
    private static void lateCreatedDoesNotRegressStartedStage() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        CountDownLatch releaseStaleGet = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.incrementAndGet() == 1) {
                // The destroyed page's GET: held back until the recreated
                // page has already seen the task start, then answers with
                // the earlier "created" stage it observed.
                if (!releaseStaleGet.await(15, TimeUnit.SECONDS)) {
                    throw new IOException("stale GET was never released");
                }
                exchange.getResponseHeaders().set("X-Travel-Native-Task", "t1 created");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else if (gets.get() == 2) {
                // The recreated page's first GET on the same receipt.
                exchange.getResponseHeaders().set("X-Travel-Native-Task", "t1 started");
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var client = new PlanTripClient(endpoint(server), true);
            AsyncPlanTrip request = new AsyncPlanTrip(twoStops(), "慢慢逛");
            AtomicBoolean oldAlive = new AtomicBoolean(true);
            List<String> oldProgress = new CopyOnWriteArrayList<>();
            List<String> newProgress = new CopyOnWriteArrayList<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicReference<PlanTripClient.Draft> delivered = new AtomicReference<>();
            Thread oldPage = new Thread(() -> {
                try {
                    request.await(client, oldAlive::get, oldProgress::add);
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                }
            });
            // Daemon: a failed assertion must end the JVM at once, not wait
            // out the request deadline in a surviving polling thread.
            oldPage.setDaemon(true);
            oldPage.start();
            long waitDeadline = System.currentTimeMillis() + 15_000;
            while (gets.get() < 1 && System.currentTimeMillis() < waitDeadline) Thread.sleep(25);
            check(posts.get() == 1 && gets.get() >= 1,
                "ticket submitted once and the first GET is in flight before rotation");

            // Rotation destroys the old page while its GET is still held;
            // the recreated page resumes the same retained request.
            oldAlive.set(false);
            Thread newPage = new Thread(() -> {
                try {
                    delivered.set(request.await(client, () -> true, newProgress::add));
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                }
            });
            newPage.setDaemon(true);
            newPage.start();
            waitDeadline = System.currentTimeMillis() + 15_000;
            while (!"t1 started".equals(request.stage())
                    && System.currentTimeMillis() < waitDeadline) Thread.sleep(25);
            check("t1 started".equals(request.stage()),
                "recreated page sees the task started, stage=" + request.stage());

            // Now the destroyed page's GET finally answers "t1 created".
            releaseStaleGet.countDown();
            oldPage.join(10_000);
            check(!oldPage.isAlive(), "destroyed page's polling winds down");
            check("t1 started".equals(request.stage()),
                "late created must not regress the stage, stage=" + request.stage());
            check(!oldProgress.contains("t1 created")
                    && !newProgress.contains("t1 created"),
                "late created is not forwarded as progress: old=" + oldProgress
                    + " new=" + newProgress);

            newPage.join(15_000);
            check(!newPage.isAlive(), "recreated page finishes polling");
            check(failure.get() == null, "no polling failure: " + failure.get());
            check(posts.get() == 1,
                "stage regression check does not resend the POST, got " + posts.get());
            check(delivered.get() != null
                    && delivered.get().route().stops().size() == 2,
                "recreated page still receives the draft from the original receipt");
            check("t1 started".equals(request.stage()),
                "stage stays started after the draft, stage=" + request.stage());
        } finally {
            releaseStaleGet.countDown();
            server.stop(0);
        }
    }


    /** Issue #619: the status GET already answered a terminal 200, but
     *  its body carries non-ASCII text transcoded to Latin-1 while
     *  labelled UTF-8. That is a damaged reply like a structurally
     *  broken draft, not a transient network fault: poll must surface
     *  INVALID_REPLY at once instead of letting AsyncPlanTrip repoll
     *  the finished receipt until the whole-request deadline. A
     *  Latin-1 waiting 202 body stays awaiting (#168). */
    private static void latin1Terminal200IsInvalidReplyNotTransient() throws Exception {
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = (gets.incrementAndGet() == 1
                ? roadDraft().replace("\"notes\":[]", "\"notes\":[\"caf\u00e9\"]")
                : "{\"state\":\"awaiting_reply\",\"note\":\"caf\u00e9\"}")
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(gets.get() == 1 ? 200 : 202, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        try {
            var client = new PlanTripClient(endpoint(server), true);
            long deadline = System.nanoTime() + 60_000_000_000L;
            OvsaClient.Failure failure = null;
            try {
                client.poll(twoStops(), "Bearer test", deadline, stage -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            check(failure != null && failure.problem == OvsaClient.Problem.INVALID_REPLY
                    && failure.status == 200,
                "issue 619: Latin-1 terminal 200 is INVALID_REPLY, got "
                    + (failure == null ? "no failure" : failure.problem + "/" + failure.status));
            check(gets.get() == 1, "issue 619: terminal 200 polled once, got " + gets.get());
            check(client.poll(twoStops(), "Bearer test", deadline, stage -> { }).draft() == null,
                "issue 619: unreadable waiting 202 stays awaiting (#168)");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #124: the POST is accepted but its 202 body stalls past the
     *  6 s read timeout. The client must GET the original receipt (the
     *  server can already answer it) instead of reporting TIMED_OUT, and
     *  must not submit a second POST. */
    private static void stalledPostRecoversOnOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                // Accepted, but only part of the 202 body arrives before
                // the response stalls past the client's read timeout.
                byte[] partial = "{\"state\":\"awaiting".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, partial.length + 32);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().flush();
                Thread.sleep(8_000);
                exchange.close();
            } else {
                gets.incrementAndGet();
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1, "stalled POST is submitted exactly once");
            check(gets.get() == 1, "stalled POST is followed by one receipt GET, got " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the GET after a stalled POST uses the submitted receipt");
            check(draft.route().stops().stream().map(stop -> stop.id).toList()
                    .equals(List.of("A", "B")),
                "draft recovered after a stalled POST keeps both stops");
            var road = draft.legs().get(0).road();
            check(road != null && road.seconds() == 600 && road.lines().size() == 2,
                "draft recovered after a stalled POST keeps the road");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #124: same uncertainty when the POST connection drops
     *  mid-body instead of stalling; only the receipt GET may follow. */
    private static void droppedPostRecoversOnOriginalReceipt() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                byte[] partial = "{\"state\":\"awaiting".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, partial.length + 32);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().flush();
                exchange.close();
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1 && gets.get() == 1,
                "dropped POST is not resent; the original receipt is queried once");
            check(draft.route().stops().size() == 2,
                "draft recovered after a dropped POST keeps both stops");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #124: an explicit HTTP rejection of the submission is a
     *  definite outcome; it surfaces at once with no receipt GET. */
    private static void explicitSubmitRejectionIsNotPolled() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 429, "{\"error\":\"busy\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 429
                    && failure.problem == OvsaClient.Problem.BUSY,
                "explicit submit rejection surfaces immediately");
            check(posts.get() == 1 && gets.get() == 0,
                "explicit submit rejection is not polled and not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #341: the gateway forwarded the POST and the backend kept
     *  the receipt, but the reply path failed with a bare 502/503/504
     *  (no {"error":...} body). That does not prove rejection: the same
     *  receipt must be polled, with no second POST. */
    private static void bareGatewaySubmitPollsOriginalReceipt(int gateway)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                submittedReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] body = "Bad Gateway".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(gateway, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                gets.incrementAndGet();
                polledReceipt.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            check(posts.get() == 1 && gets.get() == 1,
                "bare gateway " + gateway + " on submit polls the original receipt once, got POST "
                    + posts.get() + " GET " + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "the GET after a bare gateway " + gateway + " uses the submitted receipt");
            check(draft.route().stops().size() == 2,
                "draft recovered after a bare gateway " + gateway + " on submit");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #341 control: a gateway status carrying an explicit
     *  {"error":...} body is a definite rejection and is not polled. */
    private static void explicitGatewaySubmitRejectionIsNotPolled() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 502, "{\"error\":\"plan_trip_failed\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 502,
                "explicit gateway rejection on submit surfaces immediately");
            check(posts.get() == 1 && gets.get() == 0,
                "explicit gateway rejection on submit is not polled and not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #341 control: a bare 400 is still a definite client-error
     *  rejection, not gateway uncertainty, and is not polled. */
    private static void bareClientErrorSubmitIsNotPolled() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                byte[] body = "Bad Request".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(400, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                gets.incrementAndGet();
                reply(exchange, 200, roadDraft());
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 400,
                "bare 400 on submit surfaces immediately");
            check(posts.get() == 1 && gets.get() == 0,
                "bare 400 on submit is not polled and not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #252: the service does not offer /api/plan-trip at all, so
     *  the very first POST answers 404 not_found. That is a missing
     *  endpoint, not a missing receipt: no ticket was accepted, nothing
     *  is polled or resent, and the failure must not be classified as a
     *  lost receipt. A bare 404 on the POST means the same. */
    private static void submit404IsMissingEndpointNotMissingReceipt() throws Exception {
        for (String body : List.of("{\"error\":\"not_found\"}", "not found")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    reply(exchange, 404, body);
                } else {
                    gets.incrementAndGet();
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                OvsaClient.Failure failure = null;
                try {
                    new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                        new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
                } catch (OvsaClient.Failure expected) {
                    failure = expected;
                }
                check(failure != null && failure.status == 404
                        && failure.problem == OvsaClient.Problem.ENDPOINT_NOT_FOUND,
                    "submit 404 (" + body + ") is a missing endpoint, got "
                        + (failure == null ? null : failure.problem));
                check(posts.get() == 1 && gets.get() == 0,
                    "submit 404 is neither polled nor resent");
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #252 control: accepted first, then the status GET answers
     *  404 trip_receipt_unknown -- that one really is a missing receipt
     *  and must keep its own classification. */
    private static void poll404ReceiptUnknownStaysReceiptUnknown() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 404, "{\"error\":\"trip_receipt_unknown\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 404
                    && failure.problem == OvsaClient.Problem.RECEIPT_UNKNOWN,
                "poll 404 trip_receipt_unknown stays a missing receipt, got "
                    + (failure == null ? null : failure.problem));
            check(posts.get() == 1 && gets.get() == 1,
                "unknown receipt is not resent or repolled");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #124: if the stalled POST never landed, the receipt GET
     *  says so (404); that answer surfaces instead of a false claim
     *  that the task was accepted or a bare timeout. */
    private static void stalledPostUnknownReceiptIsNotClaimedAccepted() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                byte[] partial = "{\"state\":\"awaiting".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, partial.length + 32);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().flush();
                Thread.sleep(8_000);
                exchange.close();
            } else {
                gets.incrementAndGet();
                reply(exchange, 404, "{\"error\":\"unknown receipt\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 404,
                "unknown receipt after a stalled POST surfaces as 404, got "
                    + (failure == null ? "no failure" : failure.problem + "/" + failure.status));
            check(posts.get() == 1 && gets.get() == 1,
                "unknown receipt is queried once and the POST is not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #494: the POST was accepted (202), then one status GET is
     *  rate-limited (429 + Retry-After). That is not a submit-time queue
     *  rejection: polling must continue on the same receipt after the
     *  advertised delay, with no second POST, and return the draft.
     *  Covers a bare/generic gateway body and a recognised busy code. */
    private static void status429RecoversOnOriginalReceipt() throws Exception {
        for (String body : List.of(
                "{\"error\":\"busy\"}",
                "{\"error\":\"itinerary_busy\"}")) {
            AtomicInteger posts = new AtomicInteger();
            AtomicInteger gets = new AtomicInteger();
            AtomicReference<String> submittedReceipt = new AtomicReference<>();
            AtomicReference<String> polledReceipt = new AtomicReference<>();
            AtomicReference<Long> firstGetAt = new AtomicReference<>();
            AtomicReference<Long> secondGetAt = new AtomicReference<>();
            HttpServer server = server(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) {
                    posts.incrementAndGet();
                    submittedReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                } else if (gets.incrementAndGet() == 1) {
                    polledReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    firstGetAt.set(System.nanoTime());
                    exchange.getResponseHeaders().set("Retry-After", "3");
                    reply(exchange, 429, body);
                } else {
                    polledReceipt.set(
                        exchange.getRequestHeaders().getFirst("Authorization"));
                    secondGetAt.set(System.nanoTime());
                    reply(exchange, 200, roadDraft());
                }
            });
            try {
                var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                    .await(new PlanTripClient(endpoint(server), true),
                        () -> true, stage -> { });
                check(posts.get() == 1 && gets.get() == 2,
                    "status 429 " + body + " repolls the same receipt once, "
                        + "POST once, got POST " + posts.get()
                        + " GET " + gets.get());
                check(submittedReceipt.get() != null
                        && submittedReceipt.get().equals(polledReceipt.get()),
                    "the repoll after a status 429 uses the submitted receipt");
                check(draft.route().stops().size() == 2,
                    "draft recovered after a status 429 " + body);
                long gapMs = (secondGetAt.get() - firstGetAt.get()) / 1_000_000L;
                check(gapMs >= 2_500,
                    "429 Retry-After honoured before repolling, gap was "
                        + gapMs + " ms");
            } finally {
                server.stop(0);
            }
        }
    }

    /** Issue #494 control: a 429 carrying an explicit terminal code is
     *  the receipt's real outcome, not rate limiting, and ends the wait. */
    private static void explicitTerminalCodeOn429IsTerminal() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 429, "{\"error\":\"plan_trip_failed\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true),
                    () -> true, stage -> { });
            } catch (OvsaClient.Failure expected) {
                failure = expected;
            }
            check(failure != null && failure.status == 429
                    && failure.problem == OvsaClient.Problem.UNAVAILABLE,
                "explicit terminal code on 429 surfaces as a terminal failure");
            check(posts.get() == 1 && gets.get() == 1,
                "explicit terminal code on 429 is not retried, POST not resent");
        } finally {
            server.stop(0);
        }
    }

    /** Issue #126: one terminal 502 with the given error code must surface
     *  as exactly the expected problem, without retrying the receipt. */
    private static void terminalCodeClassifies(String code, OvsaClient.Problem expected)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(exchange.getRequestMethod())) {
                posts.incrementAndGet();
                reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
            } else {
                gets.incrementAndGet();
                reply(exchange, 502, "{\"error\":\"" + code + "\"}");
            }
        });
        try {
            OvsaClient.Failure failure = null;
            try {
                new AsyncPlanTrip(twoStops(), "慢慢逛").await(
                    new PlanTripClient(endpoint(server), true), () -> true, stage -> { });
            } catch (OvsaClient.Failure caught) {
                failure = caught;
            }
            check(failure != null && failure.status == 502 && failure.problem == expected,
                code + " classifies as " + expected + ", got "
                    + (failure == null ? "no failure" : failure.problem + "/" + failure.status));
            check(posts.get() == 1 && gets.get() == 1,
                code + " is terminal: not retried, POST not resent");
        } finally {
            server.stop(0);
        }
    }

    private interface Handler { void handle(HttpExchange exchange) throws Exception; }


    /** Issue #697: a 202 already arrived with Retry-After: 9, but its
     *  waiting body stalls past the 6 s read timeout. The hint was
     *  read from the headers, yet the body-read IOException dropped
     *  it: on the submit POST the first status GET went out at once
     *  (~6 s after the headers), and on a status GET the next poll
     *  used the default pause (~8 s). The next query on the same
     *  receipt must wait out the advertised hint measured from the
     *  202 headers, and the POST is never resent. */
    private static void stalled202BodyKeepsRetryAfter(boolean submitSide)
            throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> submittedReceipt = new AtomicReference<>();
        AtomicReference<String> polledReceipt = new AtomicReference<>();
        AtomicReference<Long> hintedAt = new AtomicReference<>();
        AtomicReference<Long> nextGetAt = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean post = "POST".equals(exchange.getRequestMethod());
            if (post) {
                posts.incrementAndGet();
                submittedReceipt.set(
                    exchange.getRequestHeaders().getFirst("Authorization"));
                if (!submitSide) {
                    reply(exchange, 202, "{\"state\":\"awaiting_reply\"}");
                    return;
                }
            } else if (gets.incrementAndGet() == 1 && !submitSide) {
                polledReceipt.set(
                    exchange.getRequestHeaders().getFirst("Authorization"));
            } else {
                polledReceipt.set(
                    exchange.getRequestHeaders().getFirst("Authorization"));
                nextGetAt.set(System.nanoTime());
                reply(exchange, 200, roadDraft());
                return;
            }
            // The hinted 202: headers plus one body byte, then stall
            // past the client's 6 s read timeout.
            hintedAt.set(System.nanoTime());
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "9");
            exchange.sendResponseHeaders(202, 64);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            Thread.sleep(8_000);
            exchange.close();
        });
        try {
            var draft = new AsyncPlanTrip(twoStops(), "慢慢逛")
                .await(new PlanTripClient(endpoint(server), true),
                    () -> true, stage -> { });
            String side = submitSide ? "submit" : "poll";
            check(posts.get() == 1,
                "issue 697 " + side + ": stalled 202 body does not resend the POST");
            check(gets.get() == (submitSide ? 1 : 2),
                "issue 697 " + side + ": same receipt queried once more, got "
                    + gets.get());
            check(submittedReceipt.get() != null
                    && submittedReceipt.get().equals(polledReceipt.get()),
                "issue 697 " + side + ": the next query uses the submitted receipt");
            check(draft.route().stops().size() == 2,
                "issue 697 " + side + ": draft recovered after the stalled 202 body");
            long gapMs = (nextGetAt.get() - hintedAt.get()) / 1_000_000L;
            check(gapMs >= 8_700,
                "issue 697 " + side + ": Retry-After: 9 survives the stalled "
                    + "202 body, gap was " + gapMs + " ms");
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer server(Handler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // The stalled handler must not block the retry on the same server,
        // and its threads must not keep the test JVM alive afterwards.
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/api/plan-trip", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception stalledOrBroken) {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static String endpoint(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/plan-trip";
    }

    private static void reply(HttpExchange exchange, int code, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static ItineraryRoute twoStops() {
        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        return ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
    }

    private static String roadDraft() {
        return """
            {"draft":{"status":"draft","revision":"123e4567-e89b-12d3-a456-426614174000",
             "coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false},
               {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
             "legs":[{"fromPlaceId":"A","toPlaceId":"B","mode":"walk","status":"ready",
               "durationSeconds":600,
               "geometryParts":[[[120.12,30.25],[120.15,30.26]],[[120.15,30.26],[120.17,30.26]]]}],
             "notes":[]}}
            """;
    }

    private static void unicodeNoteLimits(String revision, ItineraryRoute selected) throws Exception {
        for (String value : List.of("字".repeat(180), "字".repeat(179) + "🌏",
                "🌏".repeat(180), "e\u0301".repeat(90))) {
            JSONObject raw = new JSONObject(response(revision));
            JSONObject body = raw.getJSONObject("draft");
            body.getJSONArray("stops").getJSONObject(1).put("note", value);
            body.getJSONArray("notes").put(0, value);
            var async = PlanTripClient.parse(raw, selected);
            var wire = MapDraftWire.parse(raw.toString(), selected);
            check(async.stopNotes().get(1).equals(value) && async.notes().get(0).equals(value),
                "async draft preserves both notes at the Unicode boundary");
            check(wire.stopNotes.get(1).equals(value) && wire.notes.get(0).equals(value),
                "map wire preserves both notes at the Unicode boundary");
        }
        for (String value : List.of("字".repeat(181), "🌏".repeat(181), "e\u0301".repeat(91))) {
            for (boolean stopNote : new boolean[] { false, true }) {
                JSONObject raw = new JSONObject(response(revision));
                JSONObject body = raw.getJSONObject("draft");
                if (stopNote) body.getJSONArray("stops").getJSONObject(1).put("note", value);
                else body.getJSONArray("notes").put(0, value);
                try {
                    PlanTripClient.parse(raw, selected);
                    throw new AssertionError("async draft accepted an overlong note");
                } catch (org.json.JSONException | OvsaClient.Failure expected) {
                    assertions++;
                }
                try {
                    MapDraftWire.parse(raw.toString(), selected);
                    throw new AssertionError("map wire accepted an overlong note");
                } catch (org.json.JSONException | OvsaClient.Failure expected) {
                    assertions++;
                }
            }
        }
    }

    private static String response(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"B","name":"乙测试点","longitude":120.17,"latitude":30.26,"lockedVisited":false},
               {"placeId":"A","name":"甲测试点","longitude":120.12,"latitude":30.25,"lockedVisited":false,"note":"早点到"},
               {"placeId":"C","name":"丙测试点","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[
               {"fromPlaceId":"B","toPlaceId":"A","mode":"walk","status":"pending"},
               {"fromPlaceId":"A","toPlaceId":"C","mode":"taxi","status":"unavailable"}],
             "notes":["慢慢逛"]}}
            """.formatted(revision);
    }

    private static String prefixedResponse(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"S","name":"建议从南门进","longitude":120.12,"latitude":30.25,"lockedVisited":false,"note":"带水"},
               {"placeId":"M","name":"提示：南门集合","longitude":120.17,"latitude":30.26,"lockedVisited":false},
               {"placeId":"L","name":"西湖南门","longitude":120.22,"latitude":30.27,"lockedVisited":false}],
             "legs":[
               {"fromPlaceId":"S","toPlaceId":"M","mode":"walk","status":"pending"},
               {"fromPlaceId":"M","toPlaceId":"L","mode":"taxi","status":"unavailable"}],
             "notes":["慢慢逛"]}}
            """.formatted(revision);
    }

    private static String singleResponse(String revision) {
        return """
            {"draft":{"status":"draft","revision":"%s","coordinateSystem":"GCJ-02",
             "stops":[
               {"placeId":"M","name":"提示：南门集合","longitude":120.17,"latitude":30.26,"lockedVisited":false}],
             "legs":[],
             "notes":[]}}
            """.formatted(revision);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
}
