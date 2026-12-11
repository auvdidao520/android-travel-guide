package com.example.travelguide.itinerary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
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
    private static final int TIMEOUT_MS = 315_000;
    private static final int READ_MS = 6_000;
    private final URL submit, status;
    private final boolean local;

    PlanTripClient(String endpoint, boolean debug) {
        local = endpoint.startsWith("http://");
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
                    result.add(PlanRow.transport(leg.road != null ? "建议" + leg.label() + " · 高德约 " + RouteEstimate.duration(leg.road)
                        : "建议" + leg.label() + (leg.state.equals("pending") ? " · 路线待查询" : " · 暂无高德路线")));
                }
            }
            for (String note : notes) result.add(PlanRow.tip("提示：" + note));
            return result;
        }
    }

    Draft plan(ItineraryRoute route, String goal, Consumer<String> progress) throws IOException, InterruptedException {
        String authorization = "Bearer " + newCapability();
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
        long deadline=System.nanoTime()+TIMEOUT_MS*1_000_000L;
        try {
            // Do not resend the POST. Poll only the exact capability formed for this submission.
            boolean pollImmediately=false;
            try {
                call(submit,authorization,request,deadline,progress);
            } catch (OvsaClient.Failure explicitRejection) {
                // The server answered with a definite HTTP status: report
                // it at once, never poll a receipt it refused.
                throw explicitRejection;
            } catch (IOException | JSONException uncertain) {
                // No definite answer (the accepted 202 body stalled past
                // the read timeout, the connection dropped, the reply was
                // truncated): the submission may already be accepted, so
                // keep the original receipt and ask it directly, exactly
                // like AsyncMapDraft.startOnce. If the receipt does not
                // exist, the GET's own status says so below; acceptance
                // is never assumed here.
                if (System.nanoTime()>=deadline) throw new SocketTimeoutException();
                pollImmediately=true;
            }
            while (true) {
                if (Thread.interrupted()) throw new InterruptedException();
                // After an uncertain submission the receipt is checked at
                // once; a confirmed submission keeps the 2 s pacing.
                if (pollImmediately) pollImmediately=false;
                else Thread.sleep(Math.min(2_000, OvsaClient.remaining(deadline)));
                JSONObject result;
                try {
                    result=call(status,authorization,null,deadline,progress);
                } catch (OvsaClient.Failure terminal) {
                    // A received HTTP status is the receipt's real outcome
                    // (cancelled, failed, invalid reply): never retry it.
                    throw terminal;
                } catch (IOException transientFault) {
                    // No status was received (one poll stalled past its read
                    // timeout, connection reset, ...). The accepted task may
                    // still finish, so keep polling the same receipt until
                    // the whole-request deadline; the loop's sleep paces the
                    // retry and remaining() ends it once the budget is spent.
                    if (System.nanoTime()>=deadline) throw new SocketTimeoutException();
                    continue;
                }
                if(result!=null) return parse(result,route);
            }
        } catch (SocketTimeoutException e) {
            throw new OvsaClient.Failure(OvsaClient.Problem.TIMED_OUT,0);
        } catch (JSONException | StackOverflowError e) {
            throw new OvsaClient.Failure(OvsaClient.Problem.INVALID_REPLY,200);
        }
    }

    private JSONObject call(URL url, String authorization, byte[] body, long deadline, Consumer<String> progress)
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
            if(code!=202 && (body!=null || code!=200)) throw OvsaClient.failure(c,code,deadline,READ_MS);
            String type=c.getContentType();
            if(type==null || !"application/json".equals(type.split(";",2)[0].trim().toLowerCase(Locale.ROOT))
                    || c.getContentLengthLong()>16*1024) throw new JSONException("Wrong content type or size");
            try(var in=c.getInputStream()) {
                JSONTokener tok=new JSONTokener(OvsaClient.readResponse(in,c,deadline,READ_MS));
                Object value=tok.nextValue();
                if(!(value instanceof JSONObject json)||tok.nextClean()!=0) throw new JSONException("Not a JSON receipt");
                if(code==200) return json;
                OvsaClient.fields(json,"state");
                if(!"awaiting_reply".equals(json.opt("state"))) throw new JSONException("Unknown waiting state");
                String stage=c.getHeaderField("X-Travel-Native-Task");
                if(stage!=null && stage.matches("t[0-9]{1,6} (created|started)")) progress.accept(stage);
                return null;
            }
        } finally {c.disconnect();}
    }

    private static String newCapability() {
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
        if(t.length()>180)throw new JSONException("Long note");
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
