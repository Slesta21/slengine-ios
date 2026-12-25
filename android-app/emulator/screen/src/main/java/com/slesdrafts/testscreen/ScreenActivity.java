package com.slesdrafts.testscreen;

import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;

import java.io.IOException;
import java.io.InputStream;

/** Full-screen picture from the assets; the file name comes with the intent ("image"). */
public class ScreenActivity extends Activity {
    private ImageView view;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        view = new ImageView(this);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setBackgroundColor(0xFF000000);
        view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(p);
        view.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) android.util.Log.i("TestScreen", "touch " + (int) e.getRawX() + " " + (int) e.getRawY());
            return true;
        });
        setContentView(view);
        show(getIntent());
        tick.run();
    }

    /** The game never stands still (timer), and Android only delivers a new capture when something was drawn. */
    private boolean odd;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            odd = !odd;
            view.setBackgroundColor(odd ? 0xFF000000 : 0xFF010101);
            view.postDelayed(this, 200);
        }
    };

    @Override
    protected void onNewIntent(Intent intent) {
        setIntent(intent); // restarted by Android it shows this picture again, not the first one
        show(intent);
    }

    private void show(Intent intent) {
        String name = intent.getStringExtra("image");
        if (name == null) return;
        if (name.equals("black")) { // what a protected or broken recording looks like
            view.setImageDrawable(null);
            return;
        }
        if (name.equals("match")) { // something that is no draft
            android.graphics.Bitmap field = android.graphics.Bitmap.createBitmap(80, 36, android.graphics.Bitmap.Config.ARGB_8888);
            for (int x = 0; x < 80; x++) for (int y = 0; y < 36; y++) field.setPixel(x, y, (x / 4 + y / 4) % 5 == 0 ? 0xFF6B4A2B : 0xFFC9A46A);
            view.setImageBitmap(field);
            return;
        }
        try (InputStream in = getAssets().open(name)) {
            view.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
