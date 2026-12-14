package kr.bunyangsucheop.app;

import android.graphics.Color;
import android.os.Bundle;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CallRecordingsPlugin.class);
        super.onCreate(savedInstanceState);

        // 안드로이드 15부터 앱 화면이 상태표시줄·내비게이션 바 밑까지 그려지므로,
        // 그 높이만큼 안쪽 여백을 줘서 화면이 시스템 바를 침범하지 않게 한다.
        View content = findViewById(android.R.id.content);
        content.setBackgroundColor(Color.parseColor("#FFF8F2"));
        WindowInsetsControllerCompat ctl = WindowCompat.getInsetsController(getWindow(), content);
        ctl.setAppearanceLightStatusBars(true);
        ctl.setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });

        // 뒤로 가기: 앱이 바로 꺼지지 않고, 열린 창 닫기 → 이전 화면 → 홈 → 한 번 더 누르면 종료
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (getBridge() == null || getBridge().getWebView() == null) { finish(); return; }
                getBridge().getWebView().evaluateJavascript(
                    "(function(){try{return window.sucheopBack&&window.sucheopBack()?'1':'0'}catch(e){return '0'}})()",
                    v -> { if (!"\"1\"".equals(v)) finish(); });
            }
        });
    }
}
