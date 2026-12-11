import com.example.travelguide.itinerary.ItineraryRoute;
import java.util.List;

final class ItineraryRouteHostTest {
    private static int assertions;
    public static void main(String[] args) {
        var a = new ItineraryRoute.Stop("A", "地点甲", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "地点乙", 120.17, 30.25);
        var c = new ItineraryRoute.Stop("C", "地点丙", 120.23, 30.33);
        var d = new ItineraryRoute.Stop("D", "收藏丁", 120.4, 30.37);
        var route = ItineraryRoute.ordered(List.of(a, b, c), List.of("C", "A", "B"));
        check(ids(route).equals("CAB"), "planner stop order wins over the selection order");
        var roundTrip = ItineraryRoute.parse(route.toJson());
        check(ids(roundTrip).equals("CAB"), "serialized order retained");
        check(roundTrip.stops().get(1).longitude == a.longitude
            && roundTrip.stops().get(1).latitude == a.latitude, "exact coordinate snapshot retained");
        check(ids(route.move(2, 0)).equals("BCA"), "stop can move to the start");
        check(ids(route.move(0, 2)).equals("ABC"), "stop can move to the end");
        check(ids(route.replace(1, d)).equals("CDB"), "replacement retains route position");
        check(ids(route).equals("CAB"), "editing cannot mutate the original snapshot");
        rejected(() -> route.replace(1, b), "cannot replace with a duplicate");
        rejected(() -> new ItineraryRoute.Stop("X", "异常", Double.NaN, 30), "NaN rejected");
        rejected(() -> new ItineraryRoute.Stop("X", "异常", 181, 30), "longitude range validated");
        check(ItineraryRoute.ordered(List.of(a, b), List.of("C", "A", "B")) == null,
            "no route when a result's coordinates are unavailable");
        check(ItineraryRoute.ordered(List.of(a, b), List.of("A", "B", "A")) == null, "duplicate order rejected");
        check(ItineraryRoute.ordered(List.of(a, a, b), List.of("A", "B")) == null, "ambiguous source rejected");
        check(ItineraryRoute.parse("not json") == null && ItineraryRoute.parse("[]") == null,
            "malformed or empty snapshots stay text-only");
        check(ItineraryRoute.parse("[{\"id\":\"X\",\"name\":\"地点\",\"lat\":30,\"lon\":\"120\"}]") == null,
            "coordinates from malformed storage must be numbers");
        System.out.println("PASS_ROUTE_CORE " + assertions + " assertions");
    }
    private static String ids(ItineraryRoute route) {
        String out = "";
        for (var stop : route.stops()) out += stop.id;
        return out;
    }
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        assertions++;
    }
    private static void rejected(Runnable action, String reason) {
        try { action.run(); } catch (IllegalArgumentException expected) { assertions++; return; }
        throw new AssertionError(reason);
    }
}
