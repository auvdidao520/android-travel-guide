package com.example.travelguide.places;

import android.content.Context;
import android.net.Uri;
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
import java.util.Locale;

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
        PoiResultV2 response = new PoiSearchV2(context, request).searchPOI();
        List<Place> results = new ArrayList<>();
        if (response == null || response.getPois() == null) return results;
        for (PoiItemV2 p : response.getPois()) {
            if (p == null) continue;
            String id = p.getPoiId(), name = clean(p.getTitle());
            if (id == null || id.trim().isEmpty() || name.isEmpty()) continue;
            LatLonPoint point = p.getLatLonPoint();
            Business business = p.getBusiness();
            String photo = photoUrl(p.getPhotos());
            String hours = business == null ? "" :
                    first(clean(business.getOpentimeToday()), clean(business.getOpentimeWeek()));
            String cost = category == Category.SIGHT || business == null ? "" : clean(business.getCost());
            results.add(new Place(id, category.label, name, "", clean(p.getSnippet()),
                    clean(p.getTypeDes()), hours, cost, "", photo,
                    point == null ? Double.NaN : point.getLongitude(),
                    point == null ? Double.NaN : point.getLatitude(), false));
        }
        return results;
    }

    private static String photoUrl(List<Photo> photos) {
        if (photos == null) return "";
        for (Photo photo : photos) {
            if (photo == null) continue;
            String candidate = clean(photo.getUrl());
            Uri uri = Uri.parse(candidate);
            String host = clean(uri.getHost()).toLowerCase(Locale.ROOT);
            if ("https".equalsIgnoreCase(uri.getScheme()) && (host.equals("amap.com") || host.endsWith(".amap.com")
                    || host.equals("autonavi.com") || host.endsWith(".autonavi.com"))) return candidate;
        }
        return "";
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static String first(String a, String b) { return a.isEmpty() ? b : a; }

    static List<Place> demo(Category category, String keywords) {
        Place[] samples;
        if (category == Category.SIGHT) samples = new Place[] {
            fixture("westlake", category, "西湖 · 示例", "西湖景区演示条目。", "浙江省杭州市西湖区", "湖泊景区", "全天（示例）", "免费（示例）", "约 2 小时（示例）", 120.1488, 30.2407),
            fixture("xixi", category, "西溪湿地 · 示例", "湿地景区演示条目。", "浙江省杭州市西湖区", "湿地景区", "08:00–17:00（示例）", "80 元（示例）", "约 3 小时（示例）", 120.0631, 30.2773)
        };
        else if (category == Category.FOOD) samples = new Place[] {
            fixture("food", category, "湖畔杭帮菜馆 · 示例", "虚构餐厅，仅演示列表和收藏。", "杭州湖滨一带（示例）", "杭帮菜", "11:00–21:00（示例）", "人均 90 元（示例）", "", 120.1632, 30.2529)
        };
        else samples = new Place[] {
            fixture("hotel", category, "湖滨旅舍 · 示例", "虚构旅舍，仅演示列表和收藏。", "杭州湖滨一带（示例）", "经济型住宿", "", "约 260 元（示例）", "", 120.1650, 30.2540)
        };
        List<Place> result = new ArrayList<>();
        for (Place place : samples)
            if (keywords.isEmpty() || place.name.contains(keywords)) result.add(place);
        return result;
    }

    private static Place fixture(String id, Category category, String name, String description,
            String address, String type, String hours, String cost, String duration, double lng, double lat) {
        return new Place("demo:" + id, category.label, name, description, address, type, hours,
                cost, duration, "", lng, lat, true);
    }

}
