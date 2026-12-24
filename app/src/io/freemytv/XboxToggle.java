package io.freemytv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Switches between the classic home screen and the Xbox one, then shows it. */
public class XboxToggle extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        XboxHome.toggle(this);
        startActivity(new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }
}
