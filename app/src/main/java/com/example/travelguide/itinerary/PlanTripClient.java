package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Async travel draft transport. The capability lives only for one request, never in the UI or logs. */
final class PlanTripClient {
    static final int TIMEOUT_MS = 315_000;
    private static final int READ_MS = 6_000;
    private final URL submit, status;
    private final boolean local;

    PlanTripClient(String endpoint, boolean debug) {
        local = OvsaClient.hasHttpScheme(endpoint);
        if (local && !debug) throw new IllegalArgumentException("Unsecured route service");
        submit = OvsaClient.endpoint(endpoint, local, "/api/plan-trip");
        status = OvsaClient.endpoint(endpoint + "/status", local, "/api/plan-trip/status");
    }

    record Leg(String mode, String state, RouteEstimate.Result road) {
        RouteEstimate.Mode mapMode() {
            return mode.equals("walk") ? RouteEstimate.Mode.WALK
                : mode.equals("taxi") ? RouteEstimate.Mode.DRIVE : null;
        }
        String label() {
            return mode.equals("walk") ? "步行" : mode.equals("taxi") ? "打车" : "公共交通";
        }
    }

    record Draft(String revision, ItineraryRoute route, List<String> stopNotes, List<Leg> legs,
            List<String> notes) {
        ArrayList<PlanRow> rows() {
            ArrayList<PlanRow> result = new ArrayList<>();
            for (int i=0;i<route.stops().size();i++) {
                result.add(PlanRow.stop(route.stops().get(i).name));
                if (!stopNotes.get(i).isEmpty()) result.add(PlanRow.tip("提示：" + stopNotes.get(i)));
                if (i < legs.size()) {
                    Leg leg = legs.get(i);
                    // A delivered draft is terminal: an original leg in
                    // "pending" state has no query queued behind it
                    // (TripMapPreview.pendingRoads() is empty for
                    // original legs), so it is honestly unqueried, not
                    // forever 待查询 (#330). Only an edit-changed leg
                    // with a fresh query in flight earns 待查询, via
                    // PlanRow.withRoadResults (#162).
                    result.add(PlanRow.transport(leg.road != null ? "建议" + leg.label() + " · 高德约 " + RouteEstimate.duration(leg.road)
                        : "建议" + leg.label() + (leg.state.equals("pending") ? " · 路线未查询" : " · 暂无高德路线")));
                }
            }
            for (String note : notes) result.add(PlanRow.tip("提示：" + note));
            return result;
        }
    }

    /**
     * Submit the ticket exactly once for {@code authorization}, the receipt
     * capability minted by {@link AsyncPlanTrip} before submission so the
     * same receipt can be polled across Activity recreation (#125).
     *
     * <p>A replay of the same receipt can already carry a completed
     * draft (200, #788), validated exactly like a status reply. A
     * pending acceptance (202) carries its Retry-After hint so the
     * first status query waits as advertised (#662), not only later
     * polls (#456), even if the waiting body does not match the
     * strict shape (#661): the receipt is then polled, never
     * dropped. An
     * explicit HTTP rejection surfaces at once as {@link OvsaClient.Failure}
     * and its receipt must never be polled. A bare gateway 502/503/504
     * with no explicit {@code {"error":...}} body is not such a rejection
     * (#341): the gateway may have forwarded the POST and the backend may
     * hold the receipt, so it is uncertain like any other outcome -- the
     * accepted 202 body stalled past the read timeout, the connection
     * dropped, the reply was truncated. The submission may
     * already be accepted, so an unconfirmed submission is returned
     * and the caller must ask the
     * original receipt directly instead of reporting a timeout or resending
     * the POST (#124). Acceptance is never assumed: if the receipt does not
     * exist, the status GET's own answer says so. But once the 202
     * headers themselves arrived, acceptance is known even if the
     * waiting body then stalls (#697): the submission is confirmed
     * and the remaining Retry-After paces the first query.
     */
    record Submission(boolean confirmed, int retryAfterMs, Draft draft) {}

    Submission submit(ItineraryRoute route, String goal, String authorization, long deadline,
            Consumer<String> progress) throws IOException {
        final byte[] request;
        try {
            JSONArray places = new JSONArray();
            for (var stop : route.stops()) places.put(new JSONObject().put("placeId",stop.id)
                .put("name",stop.name).put("longitude",stop.longitude).put("latitude",stop.latitude));
            request = new JSONObject().put("coordinateSystem","GCJ-02").put("goal",goal).put("selectedPlaces",places)
                .toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            throw new OvsaClient.Failure(OvsaClient.Problem.INVALID_REQUEST,0);
        }
        try {
            Reply accepted = call(submit,authorization,request,deadline,progress);
            return new Submission(true, accepted.retryAfterMs, accepted.draftFor(route));
        } catch (OvsaClient.Failure explicitRejection) {
            // A bare gateway 502/503/504 (no explicit {"error":...}
            // body) does not prove the backend refused: it may have
            // accepted and kept the receipt while the reply path failed
            // (#341). Treat it as uncertain -- poll the original
            // receipt, never resend -- unless the budget is spent. An
            // explicit error body, and definite statuses like 400,
            // stay terminal below.
            if (!explicitRejection.explicitError
                    && (explicitRejection.status == 502
                        || explicitRejection.status == 503
                        || explicitRejection.status == 504)) {
                if (System.nanoTime() >= deadline)
                    throw new OvsaClient.Failure(OvsaClient.Problem.TIMED_OUT,0);
                // Keep the gateway's advertised wait (#841): a bare
                // 503 with a valid Retry-After asks the client to
                // delay before asking again (RFC 9110 10.2.3), and
                // the first receipt GET is that next ask. Dropping
                // the parsed hint polled almost immediately.
                return new Submission(false, explicitRejection.retryAfterMs, null);
            }
            // The server answered with a definite HTTP status: report it
            // at once, never poll a receipt it refused (#124). A 404 here
            // means the planning endpoint itself is missing -- no ticket
            // was accepted, so it must not read as a lost receipt (#252).
            if (explicitRejection.status == 404
                    && explicitRejection.problem != OvsaClient.Problem.RECEIPT_UNKNOWN)
                throw new OvsaClient.Failure(OvsaClient.Problem.ENDPOINT_NOT_FOUND, 404,
                    explicitRejection.explicitError);
            throw explicitRejection;
        } catch (JSONException | CharacterCodingException | StackOverflowError e) {
            throw new OvsaClient.Failure(OvsaClient.Problem.INVALID_REPLY,200);
        } catch (IOException uncertain) {
            // No definite answer: keep the original receipt and let the
            // caller query it immediately (#124), unless the whole-request
            // budget is already spent.
            if (System.nanoTime() >= deadline)
                throw new OvsaClient.Failure(OvsaClient.Problem.TIMED_OUT,0);
            return new Submission(false, 0, null);
        }
    }

    /**
     * A gateway answered the status GET with a bare temporary status
     * (502/503/504) and no explicit {@code {"error":...}} terminal body,
     * or rate-limited the query itself (429, busy classification, #494):
     * it says nothing about the accepted receipt, so the caller keeps
     * polling the same receipt until the deadline instead of dropping
     * the draft (#151). {@code retryAfterMs} is the gateway's advertised
     * delay, or 0 when absent/unusable (caller uses its own pause).
     */
    static final class GatewayTransient extends IOException {
        final int retryAfterMs;

        GatewayTransient(int status, int retryAfterMs) {
            super("gateway " + status);
            this.retryAfterMs = retryAfterMs;
        }
    }

    /**
     * One status poll on the original receipt: the draft on 200, null while
     * still awaiting (202). A received HTTP status is the receipt's real
     * outcome and surfaces as {@link OvsaClient.Failure}; a plain
     * {@link IOException} means no status was received and the caller may
     * keep polling the same receipt until the deadline (#112). A bare
     * gateway 502/503/504 without a terminal error body is likewise not
     * the receipt's outcome and surfaces as {@link GatewayTransient}
     * (#151); an explicit error body (e.g. 502 plan_trip_failed) stays
     * terminal. An unreadable or truncated 202 waiting body is still
     * awaiting, never a terminal invalid reply (#168); only a damaged
     * 200 draft body is {@code INVALID_REPLY}.
     */
    /** One status poll's outcome: the draft, or null while awaiting
     *  with the 202's advertised Retry-After pacing the next poll
     *  of the same receipt (#456); 0 means no usable hint. */
    record Poll(Draft draft, int retryAfterMs) {}

    Poll poll(ItineraryRoute route, String authorization, long deadline,
            Consumer<String> progress) throws IOException {
        try {
            Reply reply = call(status,authorization,null,deadline,progress);
            return new Poll(reply.draftFor(route), reply.retryAfterMs);
        } catch (JSONException | CharacterCodingException | StackOverflowError e) {
            // A terminal 200 whose body cannot even be decoded (e.g.
            // non-ASCII text transcoded to Latin-1 but labelled
            // UTF-8) is a damaged reply like a structurally broken
            // draft (#619), not a transient network fault: letting
            // the coding exception escape as a plain IOException
            // made the caller repoll the finished receipt until the
            // deadline and report a timeout. A waiting 202's
            // unreadable body never reaches here (#168).
            throw new OvsaClient.Failure(OvsaClient.Problem.INVALID_REPLY,200);
        }
    }

    /** A 200/202 reply body; retryAfterMs only on a waiting 202,
     *  whether the submit acceptance (#662) or a status poll (#456). */
    private record Reply(JSONObject json, int retryAfterMs) {
        Draft draftFor(ItineraryRoute route) throws JSONException, OvsaClient.Failure {
            return json == null ? null : parse(json, route);
        }
    }

    private Reply call(URL url, String authorization, byte[] body, long deadline, Consumer<String> progress)
            throws IOException, JSONException {
        HttpURLConnection c=(HttpURLConnection)(local ? url.openConnection(Proxy.NO_PROXY) : url.openConnection());
        try {
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(Math.min(4_000,OvsaClient.remaining(deadline)));
            c.setReadTimeout(Math.min(READ_MS,OvsaClient.remaining(deadline)));
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("Authorization",authorization);
            if(body!=null) {
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                c.setRequestProperty("Prefer","respond-async");
                c.setRequestProperty("X-Travel-Route-Evidence","amap-v5-parts");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                try(var out=c.getOutputStream()){out.write(body);}
            }
            int code=c.getResponseCode();
            // Classify by the server's error code, not the status alone:
            // a stopped trip must not read as a damaged reply (#126).
            if(code!=202 && code!=200) {
                OvsaClient.Failure failure=OvsaClient.failure(c,code,deadline,READ_MS);
                // Only the status GET gets this grace here: the ticket
                // is already accepted, and a bare gateway 502/503/504
                // with no terminal error body is not its outcome (#151).
                // On the submission POST the same bare gateway status
                // is handled in submit() as an uncertain outcome that
                // polls the original receipt (#341).
                if(body==null && !failure.explicitError
                        && (code==502 || code==503 || code==504))
                    throw new GatewayTransient(code,retryAfterMs(c));
                // A rate-limited status GET on an accepted ticket is
                // likewise not its outcome (#494): 429 here is the
                // gateway throttling the query, not the submit-time
                // queue rejecting a new ticket, so keep polling the
                // same receipt after Retry-After until the deadline
                // instead of reporting the service busy and dropping
                // a draft the receipt can still deliver. Only a busy
                // classification earns this -- a 429 carrying an
                // explicit terminal code (classified otherwise, e.g.
                // plan_trip_failed) stays terminal below, and a POST
                // 429 remains a definite submit rejection.
                if(body==null && code==429
                        && failure.problem==OvsaClient.Problem.BUSY)
                    throw new GatewayTransient(code,retryAfterMs(c));
                throw failure;
            }
            // The 202 itself is the server saying the ticket was
            // accepted and is not done yet; the waiting body only
            // confirms it. If that body arrives truncated, carries an
            // extra wrapper field, or otherwise does not match the
            // strict shape, the ticket is still awaiting -- report
            // null so the caller polls the same receipt until the
            // deadline instead of abandoning an accepted ticket as an
            // invalid reply, on the first POST exactly as on a status
            // GET (#168, #661). Explicit outcomes (failed, cancelled,
            // unknown receipt, a definite submit rejection) arrive as
            // non-202 statuses and were handled above, and a damaged
            // 200 draft body stays terminal below. A body that cannot
            // even be read (dropped/stalled) after the 202 headers
            // arrived is likewise still awaiting (#697): the status
            // and its Retry-After are already known, so the hint
            // must not be dropped with the body. Only a failure
            // before any response headers keeps #124's
            // uncertain-outcome path.
            boolean waitingPoll=code==202;
            long headersAtNanos=System.nanoTime();
            // A still-processing 202 may advertise when to ask again
            // -- on a status poll (#456) and on the submit acceptance
            // itself, pacing the first query (#662). Read the hint
            // before the body so even an unreadable waiting body
            // (#168) keeps the pacing. The value is capped like the
            // gateway form (#364).
            int retryAfterMs=code==202 ? retryAfterMs(c) : 0;
            // Likewise the progress header on a 202 (#682): read and
            // validate it on its own, before the waiting body, so a
            // body that cannot be interpreted (extra wrapper field,
            // unknown state wording) still delivers this valid
            // stage with its pacing instead of leaving the page on
            // "created" until the draft lands. A malformed header
            // is not trusted, and AsyncPlanTrip's monotone guard
            // (#175) keeps a late stage from regressing progress.
            if(code==202) {
                String stage=c.getHeaderField("X-Travel-Native-Task");
                if(stage!=null && stage.matches("t[0-9]{1,6} (created|started)")) progress.accept(stage);
            }
            try {
                String type=c.getContentType();
                if(type==null || !"application/json".equals(type.split(";",2)[0].trim().toLowerCase(Locale.ROOT))
                        || c.getContentLengthLong()>16*1024) throw new JSONException("Wrong content type or size");
                try(var in=c.getInputStream()) {
                    JSONTokener tok=new JSONTokener(OvsaClient.readResponse(in,c,deadline,READ_MS,code));
                    Object value=tok.nextValue();
                    if(!(value instanceof JSONObject json)||tok.nextClean()!=0) throw new JSONException("Not a JSON receipt");
                    if(code==200) return new Reply(json,0);
                    OvsaClient.fields(json,"state");
                    if(!"awaiting_reply".equals(json.opt("state"))) throw new JSONException("Unknown waiting state");
                    return new Reply(null,remainingRetryAfterMs(retryAfterMs,headersAtNanos));
                }
            } catch (JSONException | CharacterCodingException | StackOverflowError unreadable) {
                if(waitingPoll) return new Reply(null,remainingRetryAfterMs(retryAfterMs,headersAtNanos));
                throw unreadable;
            } catch (OvsaClient.Failure unreadable) {
                // fields() and the oversized-body guard report a damaged
                // body as INVALID_REPLY; on a waiting poll that is the
                // same unreadable 202 as above, not a terminal outcome.
                if(waitingPoll && unreadable.problem==OvsaClient.Problem.INVALID_REPLY)
                    return new Reply(null,remainingRetryAfterMs(retryAfterMs,headersAtNanos));
                throw unreadable;
            } catch (IOException stalledBody) {
                // The 202 headers (and Retry-After) already arrived;
                // only the waiting body stalled or dropped (#697).
                // Still awaiting, with the hint's remainder -- the
                // time spent waiting for the body counts toward it,
                // so the next query is neither early nor a whole
                // hint late. The caller's pause still caps by the
                // whole-request deadline. A 200 body failing this
                // way stays on the caller's transient/terminal path.
                if(waitingPoll)
                    return new Reply(null,remainingRetryAfterMs(retryAfterMs,headersAtNanos));
                throw stalledBody;
            }
        } finally {c.disconnect();}
    }

    // The part of a 202's Retry-After still to wait after reading
    // (or failing to read) its body (#697): the hint runs from the
    // response headers, so body time already spent counts toward
    // it. 0 when the hint has fully elapsed or none was usable;
    // callers then use their default pause, which only waits
    // longer, never earlier than the hint.
    private static int remainingRetryAfterMs(int retryAfterMs, long headersAtNanos) {
        if(retryAfterMs<=0) return 0;
        long elapsedMs=(System.nanoTime()-headersAtNanos)/1_000_000L;
        return (int)Math.max(0,retryAfterMs-elapsedMs);
    }

    // Retry-After in delay-seconds or HTTP-date form (#364), capped
    // at 15 s; 0 means absent/unusable and the caller falls back to
    // its regular poll pause. The response Date anchors a date-form
    // value against clock skew.
    static int retryAfterMs(String value, long responseDateMs, long nowMs) {
        return OvsaClient.retryAfterMs(value, responseDateMs, nowMs);
    }

    private static int retryAfterMs(HttpURLConnection c) {
        return retryAfterMs(c.getHeaderField("Retry-After"),
            c.getHeaderFieldDate("Date", 0), System.currentTimeMillis());
    }

    static String newCapability() {
        byte[] bytes=new byte[32];
        new SecureRandom().nextBytes(bytes);
        try {return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
        finally {Arrays.fill(bytes,(byte)0);}
    }

    static Draft parse(JSONObject response, ItineraryRoute original) throws JSONException, OvsaClient.Failure {
        OvsaClient.fields(response,"draft");
        JSONObject d=response.getJSONObject("draft");
        OvsaClient.fields(d,"status","revision","coordinateSystem","stops","legs","notes");
        String revision=OvsaClient.string(d.get("revision"));
        if(!"draft".equals(d.opt("status"))||!"GCJ-02".equals(d.opt("coordinateSystem"))
                ||!revision.matches("[0-9a-f-]{36}")) throw new JSONException("Invalid draft");
        Map<String,ItineraryRoute.Stop> selected=new LinkedHashMap<>();
        for(var stop:original.stops()) selected.put(stop.id,stop);
        JSONArray stops=d.getJSONArray("stops"), legs=d.getJSONArray("legs"), notes=d.getJSONArray("notes");
        if(stops.length()!=selected.size()||legs.length()!=stops.length()-1||notes.length()>5) {
            throw new JSONException("Wrong stop or leg count");
        }
        ArrayList<String> order=new ArrayList<>(), stopNotes=new ArrayList<>(), tips=new ArrayList<>();
        for(int i=0;i<stops.length();i++){
            JSONObject s=stops.getJSONObject(i);
            if(s.has("note")) OvsaClient.fields(s,"placeId","name","latitude","longitude","lockedVisited","note");
            else OvsaClient.fields(s,"placeId","name","latitude","longitude","lockedVisited");
            String id=OvsaClient.string(s.get("placeId"));
            var expected=selected.remove(id);
            if(expected==null||!expected.name.equals(s.opt("name"))||
                coordinate(s.get("longitude"),180)!=expected.longitude||coordinate(s.get("latitude"),90)!=expected.latitude||
                !Boolean.FALSE.equals(s.opt("lockedVisited"))) throw new JSONException("Changed candidate");
            order.add(id);
            stopNotes.add(s.has("note")?note(s.get("note")):"");
        }
        ItineraryRoute route=ItineraryRoute.ordered(original.stops(),order);
        if(route==null)throw new JSONException("Invalid stop order");
        List<Leg> roads=new ArrayList<>();
        for(int i=0;i<legs.length();i++){
            JSONObject l=legs.getJSONObject(i);
            if(!order.get(i).equals(l.opt("fromPlaceId"))||!order.get(i+1).equals(l.opt("toPlaceId")))
                throw new JSONException("Mismatched road");
            String mode=OvsaClient.string(l.get("mode")), state=OvsaClient.string(l.get("status"));
            if(!List.of("walk","taxi","publicTransit").contains(mode))throw new JSONException("Invalid mode");
            RouteEstimate.Result road=null;
            if(state.equals("ready")) {
                String field=l.has("geometryParts")?"geometryParts":"geometry";
                OvsaClient.fields(l,"fromPlaceId","toPlaceId","mode","status","durationSeconds",field);
                Object time=l.get("durationSeconds");
                if(!(time instanceof Integer||time instanceof Long)||((Number)time).longValue()<=0
                    ||mode.equals("publicTransit"))throw new JSONException("Invalid road duration");
                JSONArray a=l.getJSONArray(field);
                if(field.equals("geometryParts")&&a.length()<2)throw new JSONException("Invalid multipart");
                JSONArray parts=field.equals("geometryParts")?a:new JSONArray().put(a);
                road=new RouteEstimate.Result(((Number)time).longValue(),lines(parts));
            } else {
                OvsaClient.fields(l,"fromPlaceId","toPlaceId","mode","status");
                if(!List.of("pending","unavailable").contains(state))throw new JSONException("Invalid road status");
            }
            roads.add(new Leg(mode,state,road));
        }
        for(int i=0;i<notes.length();i++)tips.add(note(notes.get(i)));
        return new Draft(revision,route,List.copyOf(stopNotes),List.copyOf(roads),List.copyOf(tips));
    }

    private static String note(Object input) throws JSONException, OvsaClient.Failure {
        String t=OvsaClient.string(input);
        if(!MapDraftWire.noteLengthAllowed(t))throw new JSONException("Long note");
        return t;
    }

    private static double coordinate(Object x, double max) throws JSONException {
        if(!(x instanceof Number n)||!Double.isFinite(n.doubleValue())||Math.abs(n.doubleValue())>max)
            throw new JSONException("Invalid coordinate");
        return n.doubleValue();
    }

    private static List<List<RouteEstimate.Point>> lines(JSONArray parts) throws JSONException {
        List<List<RouteEstimate.Point>> output=new ArrayList<>();
        int total=0;
        for(int i=0;i<parts.length();i++) {
            JSONArray line=parts.getJSONArray(i);
            if(line.length()<2||(total+=line.length())>20_000)throw new JSONException("Invalid road geometry");
            List<RouteEstimate.Point> points=new ArrayList<>();
            for(int j=0;j<line.length();j++) {
                JSONArray p=line.getJSONArray(j);
                if(p.length()!=2)throw new JSONException("Wrong point dimension");
                points.add(new RouteEstimate.Point(coordinate(p.get(1),90),coordinate(p.get(0),180)));
            }
            output.add(List.copyOf(points));
        }
        if(output.isEmpty())throw new JSONException("Empty provider route");
        return List.copyOf(output);
    }
}
