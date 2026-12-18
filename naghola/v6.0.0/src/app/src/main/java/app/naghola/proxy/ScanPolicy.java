package app.naghola.proxy;

import android.content.SharedPreferences;
import org.json.JSONObject;

final class ScanPolicy {
    static final ScanPolicy UNLIMITED=new ScanPolicy(0,0,"",false);
    final int maxChecks, target;
    final String region;
    final boolean inspectRegion;

    ScanPolicy(int maxChecks, int target, String region, boolean inspectRegion) {
        this.maxChecks=Math.max(0,Math.min(75000,maxChecks));
        this.target=Math.max(0,Math.min(75000,target));
        this.region=region.matches("[A-Z]{2}") ? region:"";
        this.inspectRegion=inspectRegion || !this.region.isEmpty();
    }

    JSONObject json() throws org.json.JSONException {
        return new JSONObject().put("limit",maxChecks).put("target",target).put("region",region).put("locate",inspectRegion);
    }

    static ScanPolicy restore(JSONObject object) {
        return object==null?UNLIMITED:new ScanPolicy(object.optInt("limit"),object.optInt("target"),
                object.optString("region"),object.optBoolean("locate"));
    }

    static int workers(SharedPreferences preferences) {
        int percentage=preferences.getInt("workPower",50);
        int slots=Math.max(4,Math.min(24,Runtime.getRuntime().availableProcessors()*2));
        return Math.max(2,(slots*percentage+99)/100);
    }
}
