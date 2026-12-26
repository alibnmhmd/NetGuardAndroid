package com.alimo.netguard;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity implements AppUsageAdapter.OnAppActionListener {

    private UsageRepository repo;
    private AppUsageAdapter adapter;

    private CardView cardPermission;
    private TextView txtPeriodTotal, txtPeriodSub, txtGlobalQuota, txtGlobalSub;
    private ProgressBar barGlobalQuota;
    private Button btnRestoreGlobal;
    private Spinner spinnerPeriod, spinnerSort;
    private EditText edtSearch;

    private Date customStart = new Date();
    private Date customEnd = new Date();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            QuotaEnforcer.checkAndEnforce(MainActivity.this);
            refreshView();
            handler.postDelayed(this, 3000);
        }
    };

    private final ActivityResultLauncher<Intent> vpnLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
                if (res.getResultCode() == RESULT_OK) {
                    QuotaEnforcer.applyVpnState(this, repo);
                    refreshView();
                } else {
                    Toast.makeText(this, "VPN permission is needed to block apps.", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        repo = new UsageRepository(this);
        cardPermission = findViewById(R.id.cardPermission);
        txtPeriodTotal = findViewById(R.id.txtPeriodTotal);
        txtPeriodSub = findViewById(R.id.txtPeriodSub);
        txtGlobalQuota = findViewById(R.id.txtGlobalQuota);
        txtGlobalSub = findViewById(R.id.txtGlobalSub);
        barGlobalQuota = findViewById(R.id.barGlobalQuota);
        btnRestoreGlobal = findViewById(R.id.btnRestoreGlobal);
        spinnerPeriod = findViewById(R.id.spinnerPeriod);
        spinnerSort = findViewById(R.id.spinnerSort);
        edtSearch = findViewById(R.id.edtSearch);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 101);
        }

        findViewById(R.id.btnGrantPermission).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));

        SwitchCompat switchBoot = findViewById(R.id.switchBoot);
        switchBoot.setChecked(repo.isStartOnBoot());
        switchBoot.setOnCheckedChangeListener((b, checked) -> repo.setStartOnBoot(checked));

        findViewById(R.id.btnGlobalQuota).setOnClickListener(v -> openGlobalQuotaDialog());
        btnRestoreGlobal.setOnClickListener(v -> {
            repo.setGlobalBlockedNow(false);
            repo.saveGlobalQuota(repo.getGlobalQuotaBytes(), repo.getGlobalQuotaPeriod(), false);
            QuotaEnforcer.applyVpnState(this, repo);
            refreshView();
        });

        findViewById(R.id.btnAddUsage).setOnClickListener(v -> openAddUsageDialog());
        findViewById(R.id.btnResetUsage).setOnClickListener(v -> openResetUsageDialog());

        ArrayAdapter<String> pAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Today", "This Month", "Last 7 Days", "Last 15 Days", "Custom Range"});
        spinnerPeriod.setAdapter(pAdapter);
        spinnerPeriod.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos == 4) pickCustomRange();
                else refreshView();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        ArrayAdapter<String> sAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Highest Usage", "App Name"});
        spinnerSort.setAdapter(sAdapter);
        spinnerSort.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { refreshView(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        edtSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshView(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        RecyclerView rv = findViewById(R.id.recyclerApps);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new AppUsageAdapter(this);
        rv.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        cardPermission.setVisibility(repo.hasUsagePermission() ? View.GONE : View.VISIBLE);
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshTask);
    }

    private Date[] getSelectedRange() {
        Date today = new Date();
        Calendar cal = Calendar.getInstance();
        cal.setTime(today);
        int pos = spinnerPeriod.getSelectedItemPosition();
        if (pos == 1) {
            cal.set(Calendar.DAY_OF_MONTH, 1);
            return new Date[]{cal.getTime(), today};
        } else if (pos == 2) {
            cal.add(Calendar.DAY_OF_MONTH, -6);
            return new Date[]{cal.getTime(), today};
        } else if (pos == 3) {
            cal.add(Calendar.DAY_OF_MONTH, -14);
            return new Date[]{cal.getTime(), today};
        } else if (pos == 4) {
            return new Date[]{customStart, customEnd};
        }
        return new Date[]{today, today};
    }

    private void pickCustomRange() {
        Calendar c = Calendar.getInstance();
        new DatePickerDialog(this, (v, y, m, d) -> {
            Calendar s = Calendar.getInstance();
            s.set(y, m, d);
            customStart = s.getTime();
            new DatePickerDialog(this, (v2, y2, m2, d2) -> {
                Calendar e = Calendar.getInstance();
                e.set(y2, m2, d2);
                customEnd = e.getTime();
                refreshView();
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void refreshView() {
        cardPermission.setVisibility(repo.hasUsagePermission() ? View.GONE : View.VISIBLE);
        Date[] range = getSelectedRange();
        List<Models.AppUsageItem> items = repo.getUsageForRange(range[0], range[1]);

        Date today = new Date();
        Calendar mCal = Calendar.getInstance();
        mCal.set(Calendar.DAY_OF_MONTH, 1);
        Date monthStart = mCal.getTime();

        Map<String, Long> todayMap = new HashMap<>();
        long todayTotal = 0;
        for (Models.AppUsageItem it : repo.getUsageForRange(today, today)) {
            todayMap.put(it.packageName, it.getTotalBytes());
            todayTotal += it.getTotalBytes();
        }
        Map<String, Long> monthMap = new HashMap<>();
        long monthTotal = 0;
        for (Models.AppUsageItem it : repo.getUsageForRange(monthStart, today)) {
            monthMap.put(it.packageName, it.getTotalBytes());
            monthTotal += it.getTotalBytes();
        }

        long totalDown = 0, totalUp = 0;
        String q = edtSearch.getText().toString().trim().toLowerCase(Locale.US);
        List<Models.AppUsageItem> filtered = new ArrayList<>();

        for (Models.AppUsageItem it : items) {
            totalDown += it.bytesDown;
            totalUp += it.bytesUp;
            if (!q.isEmpty() && !it.displayName.toLowerCase(Locale.US).contains(q)) continue;
            if (it.quotaBytes > 0) {
                it.quotaUsedBytes = it.quotaPeriod == Models.QuotaPeriod.DAILY
                        ? (todayMap.containsKey(it.packageName) ? todayMap.get(it.packageName) : 0L)
                        : (monthMap.containsKey(it.packageName) ? monthMap.get(it.packageName) : 0L);
            }
            filtered.add(it);
        }

        if (spinnerSort.getSelectedItemPosition() == 1) {
            Collections.sort(filtered, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
        } else {
            Collections.sort(filtered, (a, b) -> Long.compare(b.getTotalBytes(), a.getTotalBytes()));
        }

        long grand = totalDown + totalUp;
        for (int i = 0; i < filtered.size(); i++) {
            filtered.get(i).rank = i + 1;
            filtered.get(i).sharePercent = grand > 0 ? (filtered.get(i).getTotalBytes() * 100.0) / grand : 0;
        }

        adapter.setItems(filtered);
        txtPeriodTotal.setText(Models.formatBytes(grand));
        txtPeriodSub.setText(String.format(Locale.US, "↓ %s | ↑ %s",
                Models.formatBytes(totalDown), Models.formatBytes(totalUp)));

        long gQuota = repo.getGlobalQuotaBytes();
        if (gQuota > 0) {
            long gUsed = repo.getGlobalQuotaPeriod() == Models.QuotaPeriod.DAILY ? todayTotal : monthTotal;
            int pct = (int) Math.min(100, (gUsed * 100) / gQuota);
            txtGlobalQuota.setText(String.format(Locale.US, "%s / %s",
                    Models.formatBytes(gUsed), Models.formatBytes(gQuota)));
            barGlobalQuota.setProgress(pct);
            txtGlobalSub.setText(repo.getGlobalQuotaPeriod() == Models.QuotaPeriod.DAILY
                    ? "ليمت اليوم — يتجدد تلقائياً 12:00 AM"
                    : "ليمت الشهر — يتجدد أول كل شهر");
        } else {
            txtGlobalQuota.setText("غير محدد");
            barGlobalQuota.setProgress(0);
            txtGlobalSub.setText("اضغط تحديد لوضع ليمت يومي أو شهري");
        }
        btnRestoreGlobal.setVisibility(repo.isGlobalBlockedNow() ? View.VISIBLE : View.GONE);
    }

    private void ensureVpnAndApply() {
        Intent prep = VpnService.prepare(this);
        if (prep != null) {
            vpnLauncher.launch(prep);
        } else {
            QuotaEnforcer.applyVpnState(this, repo);
        }
    }

    @Override
    public void onToggleBlock(Models.AppUsageItem item) {
        Map<String, Models.AppRule> map = repo.getAllRulesMap();
        Models.AppRule rule = map.get(item.packageName);
        if (rule == null) {
            rule = new Models.AppRule();
            rule.packageName = item.packageName;
            rule.displayName = item.displayName;
        }
        rule.isBlocked = !item.isBlocked;
        rule.autoBlockedByQuota = false;
        repo.upsertRule(rule);
        ensureVpnAndApply();
        refreshView();
    }

    @Override
    public void onSetQuota(Models.AppUsageItem item) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        EditText edtVal = new EditText(this);
        edtVal.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        edtVal.setHint("Amount (0 = remove)");
        if (item.quotaBytes > 0) edtVal.setText(String.valueOf(item.quotaBytes / (1024 * 1024)));

        Spinner unitSp = new Spinner(this);
        unitSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"MB", "GB"}));

        Spinner perSp = new Spinner(this);
        perSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"Daily (12:00 AM)", "Monthly"}));
        perSp.setSelection(item.quotaPeriod == Models.QuotaPeriod.MONTHLY ? 1 : 0);

        layout.addView(edtVal);
        layout.addView(unitSp);
        layout.addView(perSp);

        new AlertDialog.Builder(this)
                .setTitle("Set Quota: " + item.displayName)
                .setView(layout)
                .setPositiveButton("Save", (d, w) -> {
                    double v = 0;
                    try { v = Double.parseDouble(edtVal.getText().toString().trim()); } catch (Exception ignored) {}
                    long mult = unitSp.getSelectedItemPosition() == 1 ? 1024L * 1024L * 1024L : 1024L * 1024L;
                    long qBytes = (long) (v * mult);

                    Models.AppRule rule = repo.getAllRulesMap().get(item.packageName);
                    if (rule == null) {
                        rule = new Models.AppRule();
                        rule.packageName = item.packageName;
                        rule.displayName = item.displayName;
                    }
                    rule.quotaBytes = qBytes;
                    rule.quotaPeriod = perSp.getSelectedItemPosition() == 1 ? Models.QuotaPeriod.MONTHLY : Models.QuotaPeriod.DAILY;
                    repo.upsertRule(rule);
                    QuotaEnforcer.checkAndEnforce(this);
                    ensureVpnAndApply();
                    refreshView();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openGlobalQuotaDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        EditText edtVal = new EditText(this);
        edtVal.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        edtVal.setHint("Limit (0 = remove)");
        if (repo.getGlobalQuotaBytes() > 0) edtVal.setText(String.valueOf(repo.getGlobalQuotaBytes() / (1024 * 1024)));

        Spinner unitSp = new Spinner(this);
        unitSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"MB", "GB"}));

        Spinner perSp = new Spinner(this);
        perSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"Daily (12:00 AM)", "Monthly"}));
        perSp.setSelection(repo.getGlobalQuotaPeriod() == Models.QuotaPeriod.MONTHLY ? 1 : 0);

        CheckBox chkAuto = new CheckBox(this);
        chkAuto.setText("فصل النت تلقائياً عند الوصول للحد");
        chkAuto.setChecked(repo.isGlobalAutoBlock());

        layout.addView(edtVal);
        layout.addView(unitSp);
        layout.addView(perSp);
        layout.addView(chkAuto);

        new AlertDialog.Builder(this)
                .setTitle("ليمت استهلاك الجهاز")
                .setView(layout)
                .setPositiveButton("Save", (d, w) -> {
                    double v = 0;
                    try { v = Double.parseDouble(edtVal.getText().toString().trim()); } catch (Exception ignored) {}
                    long mult = unitSp.getSelectedItemPosition() == 1 ? 1024L * 1024L * 1024L : 1024L * 1024L;
                    repo.saveGlobalQuota((long) (v * mult),
                            perSp.getSelectedItemPosition() == 1 ? Models.QuotaPeriod.MONTHLY : Models.QuotaPeriod.DAILY,
                            chkAuto.isChecked());
                    QuotaEnforcer.checkAndEnforce(this);
                    ensureVpnAndApply();
                    refreshView();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openAddUsageDialog() {
        List<Models.AppUsageItem> apps = repo.getKnownAppsList();
        List<String> names = new ArrayList<>();
        names.add("Manual Entry (Custom)");
        for (Models.AppUsageItem a : apps) names.add(a.displayName);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        Spinner appSp = new Spinner(this);
        appSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));

        EditText edtLabel = new EditText(this);
        edtLabel.setHint("Entry name (e.g. Hotspot)");
        edtLabel.setText("Manual Entry");

        final Date[] chosenDate = {new Date()};
        Button btnDate = new Button(this);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        btnDate.setText("Date: " + sdf.format(chosenDate[0]));
        btnDate.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            new DatePickerDialog(this, (dp, y, m, d) -> {
                Calendar nc = Calendar.getInstance();
                nc.set(y, m, d);
                chosenDate[0] = nc.getTime();
                btnDate.setText("Date: " + sdf.format(chosenDate[0]));
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
        });

        EditText edtDown = new EditText(this);
        edtDown.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        edtDown.setHint("Download (MB)");
        edtDown.setText("100");

        EditText edtUp = new EditText(this);
        edtUp.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        edtUp.setHint("Upload (MB)");
        edtUp.setText("0");

        layout.addView(appSp);
        layout.addView(edtLabel);
        layout.addView(btnDate);
        layout.addView(edtDown);
        layout.addView(edtUp);

        new AlertDialog.Builder(this)
                .setTitle("Add Manual Usage")
                .setView(layout)
                .setPositiveButton("Add", (d, w) -> {
                    double downMb = 0, upMb = 0;
                    try { downMb = Double.parseDouble(edtDown.getText().toString().trim()); } catch (Exception ignored) {}
                    try { upMb = Double.parseDouble(edtUp.getText().toString().trim()); } catch (Exception ignored) {}
                    long downB = (long) (downMb * 1024 * 1024);
                    long upB = (long) (upMb * 1024 * 1024);
                    int idx = appSp.getSelectedItemPosition();
                    String key = idx == 0 ? ("manual:" + edtLabel.getText().toString().trim()) : apps.get(idx - 1).packageName;
                    repo.addManualUsage(chosenDate[0], key, downB, upB);
                    QuotaEnforcer.checkAndEnforce(this);
                    refreshView();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openResetUsageDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        Spinner scopeSp = new Spinner(this);
        scopeSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Today", "Selected Period", "Last 30 Days (All)"}));
        layout.addView(scopeSp);

        new AlertDialog.Builder(this)
                .setTitle("Reset Usage")
                .setMessage("Choose which usage counters to reset:")
                .setView(layout)
                .setPositiveButton("Reset", (d, w) -> {
                    int pos = scopeSp.getSelectedItemPosition();
                    if (pos == 0) {
                        Date t = new Date();
                        repo.resetUsageForRange(t, t, null);
                    } else if (pos == 1) {
                        Date[] r = getSelectedRange();
                        repo.resetUsageForRange(r[0], r[1], null);
                    } else {
                        Calendar c = Calendar.getInstance();
                        Date end = c.getTime();
                        c.add(Calendar.DAY_OF_MONTH, -30);
                        repo.resetUsageForRange(c.getTime(), end, null);
                    }
                    QuotaEnforcer.checkAndEnforce(this);
                    refreshView();
                    Toast.makeText(this, "Usage reset.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
