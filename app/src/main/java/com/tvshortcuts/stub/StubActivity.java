package com.tvshortcuts.stub;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

public class StubActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String target = null;
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(getPackageName(), PackageManager.GET_META_DATA);
            if (ai.metaData != null) target = ai.metaData.getString("tvs_target");
            Intent i = null;
            if (target != null && (target.startsWith("http://") || target.startsWith("https://"))) {
                i = browser(pm, target);
            } else if (target != null) {
                i = pm.getLeanbackLaunchIntentForPackage(target);
                if (i == null) i = pm.getLaunchIntentForPackage(target);
            }
            if (i == null) {
                Toast.makeText(this, "App not installed: " + target, Toast.LENGTH_LONG).show();
            } else {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Could not open: " + target, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    /** The TV's default browser. The built-in page view is used only if the TV has no browser. */
    private Intent browser(PackageManager pm, String url) {
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        String first = null;
        for (ResolveInfo r : pm.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)) {
            // Android TV has a fake "browser" that only says no app can do this
            if (!r.activityInfo.packageName.contains("frameworkpackagestubs")) {
                first = r.activityInfo.packageName;
                break;
            }
        }
        if (first == null) return new Intent(this, WebActivity.class).putExtra("url", url);
        ResolveInfo def = pm.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY);
        if (def == null || def.activityInfo.packageName.contains("frameworkpackagestubs")) view.setPackage(first);
        return view;
    }
}
