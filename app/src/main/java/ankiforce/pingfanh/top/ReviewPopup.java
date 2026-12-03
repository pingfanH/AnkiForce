package ankiforce.pingfanh.top;

import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebView;
import com.google.android.material.button.MaterialButton;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.IntConsumer;

final class ReviewPopup extends Dialog {
    private static final String[] RATINGS = {"忘记", "困难", "良好", "简单"};
    private final LinearLayout ratings;
    private final CardView face;

    ReviewPopup(Context context, int windowType, Plan plan, AnkiDroid.Card card, MediaFiles media, IntConsumer grade,
                Runnable snooze, Runnable openDeck, Runnable chooseFolder) {
        super(context, R.style.OverlayTheme);
        setCancelable(false);
        setContentView(R.layout.review);
        Window window = getWindow();
        window.setType(windowType);
        window.setTitle("Anki 背词弹窗");
        float density = context.getResources().getDisplayMetrics().density;
        int available = context.getResources().getDisplayMetrics().widthPixels - Math.round(28 * density);
        window.setLayout(Math.min(available, Math.round(480 * density)), WindowManager.LayoutParams.WRAP_CONTENT);

        TextView heading = findViewById(R.id.round);
        heading.setText(context.getString(R.string.round_progress, card.deckName(), plan.done(), plan.roundTarget()));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        ProgressBar progress = findViewById(R.id.progress);
        progress.setMax(plan.roundTarget());
        progress.setProgress(plan.done());
        ((TextView) findViewById(R.id.template)).setText(context.getString(R.string.template_name,
                card.modelName(), card.templateName()));
        TextView hint = findViewById(R.id.media_hint);
        Button folder = findViewById(R.id.media_setup);
        folder.setOnClickListener(v -> chooseFolder.run());
        WebView web = findViewById(R.id.card_face);
        findViewById(R.id.card_viewport).getLayoutParams().height = Math.min(Math.round(360 * density),
                Math.round(context.getResources().getDisplayMetrics().heightPixels * .38f));
        face = new CardView(web, media, card, (message, offerFolder) -> {
            hint.setText(message);
            hint.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
            folder.setVisibility(offerFolder ? View.VISIBLE : View.GONE);
        });
        Button reveal = findViewById(R.id.reveal);
        ratings = findViewById(R.id.ratings);
        for (int i = 0; i < RATINGS.length; i++) {
            int ease = i + 1;
            Button button = new MaterialButton(getContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setPadding(0, 0, 0, 0);
            button.setAllCaps(false);
            button.setTextSize(14);
            button.setText(context.getString(R.string.rating_interval, RATINGS[i], card.intervals()[i]));
            button.setOnClickListener(v -> grade.accept(ease));
            ratings.addView(button, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        reveal.setOnClickListener(v -> {
            reveal.setVisibility(View.GONE);
            face.show(true);
            ratings.setVisibility(View.VISIBLE);
        });
        findViewById(R.id.snooze).setOnClickListener(v -> snooze.run());
        findViewById(R.id.native_review).setOnClickListener(v -> openDeck.run());
    }

    @Override public void dismiss() {
        super.dismiss();
        face.close();
    }

    void showQuestion() { face.show(false); }
    void mediaChanged() { face.mediaChanged(); }
    void interruptAudio() { face.interruptAudio(); }

    void saving() {
        for (int i = 0; i < ratings.getChildCount(); i++) ratings.getChildAt(i).setEnabled(false);
        findViewById(R.id.snooze).setEnabled(false);
        findViewById(R.id.native_review).setEnabled(false);
        findViewById(R.id.media_setup).setEnabled(false);
    }
}
