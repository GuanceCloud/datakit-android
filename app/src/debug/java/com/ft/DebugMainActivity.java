package com.ft;

import android.content.Intent;
import android.app.ActivityManager;
import android.os.Process;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * For testing purposes
 *
 * @author Brandon
 */
public class DebugMainActivity extends MainActivity {
    private DebugLaunchFrameGate launchFrameGate;
    private static boolean channelOpened;
    private boolean channelScenario;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SplashActivity.logEvent("home created");
        launchFrameGate = new DebugLaunchFrameGate(this);
        channelScenario = getIntent().getBooleanExtra(SplashActivity.EXTRA_CHANNEL_PAGE,
                getPreferences(MODE_PRIVATE).getBoolean("launch_channel_page", false));
        ScrollView scrollView = findViewById(R.id.scrollView);
        ViewGroup content = (ViewGroup) scrollView.getChildAt(0);
        Button acceptanceButton = new Button(this);
        acceptanceButton.setText(R.string.historical_anr_acceptance_entry);
        acceptanceButton.setOnClickListener(view -> startActivity(
                new Intent(this, HistoricalAnrAcceptanceActivity.class)));
        content.addView(acceptanceButton, 0);

        TextView launchHelp = new TextView(this);
        launchHelp.setText(R.string.launch_test_instructions);
        content.addView(launchHelp, 0);
        CheckBox launchDelay = new CheckBox(this);
        launchDelay.setText(R.string.launch_test_delay_option);
        launchDelay.setChecked(DebugLaunchFrameGate.isEnabled(this));
        launchDelay.setOnCheckedChangeListener((button, checked) ->
                DebugLaunchFrameGate.setEnabled(this, checked));
        content.addView(launchDelay, 0);
        CheckBox channelPage = new CheckBox(this);
        channelPage.setText(R.string.launch_test_channel_option);
        channelPage.setChecked(getPreferences(MODE_PRIVATE).getBoolean("launch_channel_page", false));
        channelPage.setOnCheckedChangeListener((button, checked) -> getPreferences(MODE_PRIVATE)
                .edit().putBoolean("launch_channel_page", checked).apply());
        content.addView(channelPage, 1);
    }

    @Override protected void onResume() {
        super.onResume();
        SplashActivity.logEvent("home resumed");
        if (channelScenario && !channelOpened) {
            channelOpened = true;
            startActivity(new Intent(this, LaunchChannelActivity.class));
        }
    }

    @Override protected void onPause() {
        SplashActivity.logEvent("home paused");
        super.onPause();
    }

    @Override protected void onStop() {
        SplashActivity.logEvent("home stopped");
        super.onStop();
        if (channelScenario) {
            ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            java.util.List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            if (processes != null) {
                for (ActivityManager.RunningAppProcessInfo process : processes) {
                    if (process.uid == Process.myUid()) {
                        SplashActivity.logEvent("home stop snapshot: process=" + process.processName
                                + ",pid=" + process.pid + ",importance=" + process.importance);
                    }
                }
            }
        }
    }

    @Override protected void onDestroy() {
        if (launchFrameGate != null) launchFrameGate.close();
        SplashActivity.logEvent("home destroyed");
        super.onDestroy();
    }

}
