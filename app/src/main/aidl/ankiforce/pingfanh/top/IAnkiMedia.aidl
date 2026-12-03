package ankiforce.pingfanh.top;
import android.os.ParcelFileDescriptor;
import android.app.PendingIntent;
interface IAnkiMedia {
    String directory();
    ParcelFileDescriptor openMedia(String name);
    void showReviewWhenVisible(in PendingIntent review);
}
