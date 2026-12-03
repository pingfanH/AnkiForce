package ankiforce.pingfanh.top;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.res.Configuration;
import android.view.accessibility.AccessibilityEvent;

public final class ReviewService extends AccessibilityService {
    private final ReviewController review = new ReviewController(this, false);

    @Override protected void onServiceConnected() { review.attach(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { review.interrupt(); }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        review.configurationChanged();
    }

    @Override public boolean onUnbind(Intent intent) {
        review.detach();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        review.detach();
        super.onDestroy();
    }
}
