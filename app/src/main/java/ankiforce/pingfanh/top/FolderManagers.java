package ankiforce.pingfanh.top;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class FolderManagers {
    record Choice(String label, Intent intent) {}

    static List<Choice> available(Context context) {
        PackageManager pm = context.getPackageManager();
        Map<String, Choice> choices = new LinkedHashMap<>();
        Intent[] requests = {MediaFiles.folderPicker(context), new Intent("org.openintents.action.PICK_DIRECTORY"),
                new Intent(Intent.ACTION_GET_CONTENT).setType("resource/folder")};
        for (Intent request : requests) {
            for (ResolveInfo info : pm.queryIntentActivities(request, PackageManager.MATCH_DEFAULT_ONLY)) {
                String pkg = info.activityInfo.packageName;
                if (choices.containsKey(pkg)) continue;
                Intent explicit = new Intent(request).setComponent(new ComponentName(pkg, info.activityInfo.name));
                choices.put(pkg, new Choice(info.activityInfo.applicationInfo.loadLabel(pm).toString(), explicit));
            }
        }
        List<Choice> entries = new ArrayList<>(choices.values());
        Collator collator = Collator.getInstance();
        entries.sort((left, right) -> collator.compare(left.label(), right.label()));
        return entries;
    }
}
