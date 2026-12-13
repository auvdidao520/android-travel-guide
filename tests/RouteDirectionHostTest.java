package com.example.travelguide.itinerary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.json.JSONArray;

/** The same endpoint/duration fixture the Node adapter uses over local HTTP. */
final class RouteDirectionHostTest {
    private record Candidate(long seconds, List<List<RouteEstimate.Point>> steps) {}

    private static RouteEstimate.Point point(JSONArray raw) {
        return new RouteEstimate.Point(raw.getDouble(1), raw.getDouble(0));
    }

    public static void main(String[] args) throws Exception {
        var cases = new JSONArray(Files.readString(Path.of("server", "route-direction-fixtures.json")));
        var failures = new ArrayList<String>();
        for (int i = 0; i < cases.length(); i++) {
            var test = cases.getJSONObject(i);
            var paths = new ArrayList<Candidate>();
            var candidates = test.getJSONArray("candidates");
            for (int j = 0; j < candidates.length(); j++) {
                var candidate = candidates.getJSONObject(j);
                var lines = candidate.getJSONArray("lines");
                var steps = new ArrayList<List<RouteEstimate.Point>>();
                for (int k = 0; k < lines.length(); k++) {
                    var line = lines.getJSONArray(k);
                    var points = new ArrayList<RouteEstimate.Point>();
                    for (int n = 0; n < line.length(); n++) points.add(point(line.getJSONArray(n)));
                    steps.add(points);
                }
                paths.add(new Candidate(candidate.getLong("seconds"), steps));
            }
            RouteEstimate.Result actual = RouteEstimate.providerResult(true, paths, Candidate::seconds,
                candidate -> RouteEstimate.providerGeometry(candidate.steps(),
                    Function.identity(), Function.identity()),
                point(test.getJSONArray("origin")), point(test.getJSONArray("destination")));
            var expected = test.isNull("selected")
                ? (test.has("durationOnly") ? new Candidate(paths.get(test.getInt("durationOnly")).seconds(), List.of())
                    : new Candidate(0, List.of()))
                : paths.get(test.getInt("selected"));
            String summary = test.getString("name") + " -> " + actual.seconds() + "s " + actual.lines();
            if (expected.seconds() != actual.seconds() || !expected.steps().equals(actual.lines()))
                failures.add(summary + " expected " + expected);
            System.out.println(summary);
        }
        System.out.println("RouteDirectionHostTest: " + (cases.length() - failures.size()) + "/" + cases.length());
        if (!failures.isEmpty()) throw new AssertionError(String.join("\n", failures));
    }
}
