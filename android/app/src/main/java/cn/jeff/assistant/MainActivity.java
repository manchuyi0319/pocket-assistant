package cn.jeff.assistant;

import android.os.Bundle;
import android.webkit.WebView;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(PaNativePlugin.class);
        super.onCreate(savedInstanceState);

        // 手机侧滑 / 返回键：先让页面返回上一级（关弹层 → 退出详情 → 回到「记」）；已经到顶了才退出应用
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView wv = (bridge != null) ? bridge.getWebView() : null;
                if (wv == null) {
                    leave();
                    return;
                }
                wv.evaluateJavascript("(window.__paBack&&window.__paBack())||''", value -> {
                    if (!"\"1\"".equals(value)) {
                        leave();
                    }
                });
            }

            private void leave() {
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
    }
}
