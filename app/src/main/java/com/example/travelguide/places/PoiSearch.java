package com.example.travelguide.places;

import android.content.Context;
import com.amap.api.services.core.AMapException;
import com.amap.api.services.core.LatLonPoint;
import com.amap.api.services.core.PoiItemV2;
import com.amap.api.services.core.ServiceSettings;
import com.amap.api.services.poisearch.Business;
import com.amap.api.services.poisearch.Photo;
import com.amap.api.services.poisearch.PoiResultV2;
import com.amap.api.services.poisearch.PoiSearchV2;
import java.util.ArrayList;
import java.util.List;

final class PoiSearch {
    enum Category {
        SIGHT("景点", "110000"), FOOD("餐饮", "050000"), HOTEL("住宿", "100000");
        final String label, code;
        Category(String label, String code) { this.label = label; this.code = code; }
    }

    static List<Place> live(Context context, Category category, String region, String keywords) throws AMapException {
        ServiceSettings.updatePrivacyShow(context, true, true);
        ServiceSettings.updatePrivacyAgree(context, true);
        PoiSearchV2.Query request = new PoiSearchV2.Query(keywords, category.code, region);
        request.setCityLimit(true);
        request.setPageSize(20);
        request.setPageNum(1);
        request.setShowFields(new PoiSearchV2.ShowFields(
                PoiSearchV2.ShowFields.BUSINESS | PoiSearchV2.ShowFields.PHOTOS));
        return fromResponse(new PoiSearchV2(context, request).searchPOI(), category);
    }

    static List<Place> fromResponse(PoiResultV2 response, Category category) {
        // The SDK can return null when initialization fails (#782).
        // Let PlacesActivity offer retry; a real zero-match page is still a success.
        if (response == null) throw new IllegalStateException("Missing AMap POI response");
        List<Place> results = new ArrayList<>();
        List<PoiItemV2> pois = response.getPois();
        if (pois == null) return results;
        for (PoiItemV2 p : pois) {
            if (p == null) continue;
            String id = p.getPoiId(), name = clean(p.getTitle());
            if (id == null || id.trim().isEmpty() || name.isEmpty()) continue;
            LatLonPoint point = p.getLatLonPoint();
            Business business = p.getBusiness();
            List<String> photos = photoUrls(p.getPhotos());
            // Weekly table over the search day's hours, and a
            // today-only value keeps its query date (#814): the
            // saved place must not freeze one day as permanent.
            String hours = business == null ? "" : OpeningHours.resolve(
                    clean(business.getOpentimeToday()),
                    clean(business.getOpentimeWeek()),
                    java.time.LocalDate.now());
            String cost = category == Category.SIGHT || business == null ? "" : clean(business.getCost());
            results.add(new Place(id, category.label, name, "", clean(p.getSnippet()),
                    clean(p.getTypeDes()), hours, cost, "", photos,
                    point == null ? Double.NaN : point.getLongitude(),
                    point == null ? Double.NaN : point.getLatitude(), false));
        }
        return results;
    }

    /**
     * Every compliant photo candidate the search carried (#454), in
     * order -- not just the first, so the detail can fall through to
     * the next when the first is dead. Same HTTPS Amap/Autonavi
     * source rule as before, applied in PlacePhotoOutcome.
     */
    private static List<String> photoUrls(List<Photo> photos) {
        List<String> urls = new ArrayList<>();
        if (photos != null) {
            for (Photo photo : photos)
                if (photo != null) urls.add(clean(photo.getUrl()));
        }
        return PlacePhotoOutcome.candidates(urls);
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }
}
