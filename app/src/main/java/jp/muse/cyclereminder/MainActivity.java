package jp.muse.cyclereminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final String VERSION = "1.4";
    private static final int REQ_SYNC_OPEN = 1001;
    private static final int REQ_SYNC_CREATE = 1002;
    private static final int REQ_POST_NOTIF = 1003;

    private static final int PRIMARY = Color.rgb(0, 121, 107);
    private static final int CHIP_BG = Color.rgb(238, 243, 242);
    private static final int BG = Color.rgb(247, 248, 250);
    private static final int CARD = Color.WHITE;
    private static final int TEXT_DARK = Color.rgb(33, 37, 41);
    private static final int TEXT_MUTED = Color.rgb(117, 117, 117);
    private static final int BORDER = Color.rgb(224, 228, 232);
    private static final int DANGER = Color.rgb(198, 40, 40);
    private static final int AMBER = Color.rgb(255, 143, 0);

    private CycleLogic.Data data = new CycleLogic.Data();
    private LinearLayout contentBox;
    private LinearLayout undoBar;
    private TextView undoLabel;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean syncBusy = false;

    // 新規追加フォームの「前回やった日」状態
    private Long formLastDoneDay = null;   // 日付フィールドの値 (初期値=今日)
    private boolean formNeverDone = false; // 「まだやってない」チェック
    private TextView formDateLabel;
    private CheckBox formNeverCheck;

    // ---------- lifecycle ----------
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        data = Store.load(this);
        formLastDoneDay = Store.todayEpochDay();
        buildUi();
        render();
        AlarmHelper.scheduleAll(this);
        TaskWidgetProvider.requestUpdate(this);
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIF);
        }
        syncFromFile();
    }

    @Override protected void onResume() {
        super.onResume();
        render();
        syncFromFile();
    }

    // ---------- persistence + sync ----------
    private SharedPreferences prefs() { return getSharedPreferences("cycle_reminder", MODE_PRIVATE); }

    private Uri syncUri() {
        String s = prefs().getString("syncUri", null);
        return s == null ? null : Uri.parse(s);
    }

    /** ローカル保存 → ウィジェット更新 → 同期ファイルへ書き出し、をまとめて行う。 */
    private void persist() {
        Store.save(this, data);
        TaskWidgetProvider.requestUpdate(this);
        writeSyncFile();
    }

    private void writeSyncFile() {
        final Uri uri = syncUri();
        if (uri == null || syncBusy) return;
        syncBusy = true;
        final String json;
        try {
            json = Store.toJson(data);
        } catch (Exception e) {
            syncBusy = false;
            return;
        }
        new Thread(() -> {
            try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                if (os != null) os.write(json.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // Drive 側がオフライン等でもローカル動作は続ける
            } finally {
                syncBusy = false;
            }
        }).start();
    }

    /** 起動/復帰時: 同期ファイルを読み、差分があればマージして取り込む。 */
    private void syncFromFile() {
        final Uri uri = syncUri();
        if (uri == null || syncBusy) return;
        syncBusy = true;
        new Thread(() -> {
            String text = null;
            try {
                StringBuilder sb = new StringBuilder();
                try (InputStream is = getContentResolver().openInputStream(uri);
                     BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                text = sb.toString();
            } catch (Exception ignored) {}
            final String fileText = text;
            handler.post(() -> {
                syncBusy = false;
                if (fileText == null || fileText.trim().isEmpty()) {
                    writeSyncFile(); // 空ファイルには現状を書き込む
                    return;
                }
                try {
                    CycleLogic.Data remote = Store.fromJson(fileText);
                    CycleLogic.Data merged = CycleLogic.merge(data, remote);
                    if (!CycleLogic.equalsData(merged, data)) {
                        data = merged;
                        Store.save(MainActivity.this, data);
                        TaskWidgetProvider.requestUpdate(MainActivity.this);
                        render();
                    }
                    // マージ結果がリモートと違う場合は書き戻して伝播させる
                    if (!CycleLogic.equalsData(merged, remote)) writeSyncFile();
                } catch (Exception ignored) {}
            });
        }).start();
    }

    // ---------- UI ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(18), dp(16), dp(18), dp(14));
        View accent = new View(this);
        accent.setBackground(roundRect(PRIMARY, 3));
        header.addView(accent, new LinearLayout.LayoutParams(dp(5), dp(30)));
        TextView title = new TextView(this);
        title.setText("周期リマインダー");
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT_DARK);
        title.setPadding(dp(12), 0, 0, 0);
        header.addView(title);
        root.addView(header);
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView scroll = new ScrollView(this);
        contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.setPadding(dp(16), dp(14), dp(16), dp(24));
        scroll.addView(contentBox);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // undo bar (Snackbar 相当): 完了直後に数秒表示し、「元に戻す」で記録を取り消せる
        undoBar = new LinearLayout(this);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setPadding(dp(16), dp(8), dp(8), dp(8));
        GradientDrawable ub = new GradientDrawable();
        ub.setColor(Color.rgb(38, 50, 56));
        undoBar.setBackground(ub);
        flatten(undoBar);
        undoBar.setVisibility(View.GONE);
        undoLabel = new TextView(this);
        undoLabel.setTextColor(Color.WHITE);
        undoLabel.setTextSize(14);
        undoBar.addView(undoLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(undoBar);

        TextView footer = new TextView(this);
        footer.setText("CycleReminder v" + VERSION);
        footer.setTextSize(11);
        footer.setTextColor(TEXT_MUTED);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(6), 0, dp(8));
        root.addView(footer);
        setContentView(root);
    }

    private void render() {
        if (contentBox == null) return;
        contentBox.removeAllViews();
        long today = Store.todayEpochDay();
        ArrayList<CycleLogic.TaskData> sorted = CycleLogic.sortedByTarget(data);

        TextView head = new TextView(this);
        head.setTextSize(17);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(TEXT_DARK);
        head.setPadding(0, dp(2), 0, dp(4));
        if (sorted.isEmpty()) {
            head.setText("タスクがありません。下から追加してください");
        } else {
            int due = 0;
            for (CycleLogic.TaskData t : sorted) if (CycleLogic.targetDay(t) <= today) due++;
            head.setText(due > 0 ? "期限のタスクが " + due + " 件あります（全 " + sorted.size() + " 件）"
                                 : "全 " + sorted.size() + " 件（期限のタスクはありません）");
        }
        contentBox.addView(head);

        for (final CycleLogic.TaskData t : sorted) {
            contentBox.addView(taskCard(t, today));
        }

        contentBox.addView(addTaskCard());
        contentBox.addView(syncCard());
    }

    private LinearLayout taskCard(final CycleLogic.TaskData t, long today) {
        long target = CycleLogic.targetDay(t);
        int kind = CycleLogic.statusKind(target, today);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(flatCard(20));
        flatten(card);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(10), 0, 0);
        card.setLayoutParams(clp);

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(t.name);
        name.setTextSize(18);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(TEXT_DARK);
        line1.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView status = new TextView(this);
        status.setText(CycleLogic.relativeStatus(target, today));
        status.setTextSize(14);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setPadding(dp(12), dp(5), dp(12), dp(5));
        if (kind == CycleLogic.STATUS_OVERDUE) {
            status.setTextColor(Color.WHITE);
            status.setBackground(rippleBg(DANGER, 16, 0));
        } else if (kind == CycleLogic.STATUS_TODAY) {
            status.setTextColor(Color.WHITE);
            status.setBackground(rippleBg(PRIMARY, 16, 0));
        } else {
            status.setTextColor(TEXT_DARK);
            status.setBackground(rippleBg(CHIP_BG, 16, BORDER));
        }
        flatten(status);
        line1.addView(status);
        card.addView(line1);

        Long last = CycleLogic.lastCompletionDay(t);
        TextView sub = new TextView(this);
        sub.setTextSize(13);
        sub.setTextColor(TEXT_MUTED);
        sub.setPadding(0, dp(6), 0, 0);
        sub.setText("目標日 " + CycleLogic.formatMonthDay(target)
            + (last != null ? "　・　前回 " + CycleLogic.formatMonthDay(last) : "　・　前回 なし")
            + "　・　" + t.intervalDays + "日ごと");
        card.addView(sub);

        LinearLayout line3 = new LinearLayout(this);
        line3.setOrientation(LinearLayout.HORIZONTAL);
        line3.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams l3lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l3lp.setMargins(0, dp(8), 0, 0);
        line3.setLayoutParams(l3lp);
        TextView done = smallBtn("完了", false);
        done.setTextColor(Color.WHITE);
        done.setTypeface(Typeface.DEFAULT_BOLD);
        done.setBackground(rippleBg(PRIMARY, 18, 0));
        done.setOnClickListener(v -> promptComplete(t));
        TextView hist = smallBtn("履歴");
        hist.setOnClickListener(v -> showHistory(t));
        TextView edit = smallBtn("編集");
        edit.setOnClickListener(v -> promptEdit(t));
        TextView del = smallBtn("削除", true);
        del.setOnClickListener(v -> confirmDeleteTask(t));
        line3.addView(done);
        line3.addView(hist, gap());
        line3.addView(edit, gap());
        line3.addView(del, gap());
        card.addView(line3);
        return card;
    }

    private LinearLayout.LayoutParams gap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), 0, 0, 0);
        return lp;
    }

    private LinearLayout addTaskCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(flatCard(20));
        flatten(card);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(18), 0, 0);
        card.setLayoutParams(clp);

        TextView head = new TextView(this);
        head.setText("タスクを追加");
        head.setTextSize(16);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(TEXT_DARK);
        card.addView(head);

        final EditText nameInput = new EditText(this);
        nameInput.setHint("タスク名（例：爪切り）");
        nameInput.setSingleLine(true);
        nameInput.setTextSize(16);
        styleInput(nameInput);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(0, dp(10), 0, 0);
        card.addView(nameInput, nlp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(10), 0, 0);
        row.setLayoutParams(rlp);
        TextView il = new TextView(this);
        il.setText("完了日から");
        il.setTextSize(15);
        il.setTextColor(TEXT_DARK);
        row.addView(il);
        final EditText intervalInput = new EditText(this);
        intervalInput.setHint("14");
        intervalInput.setSingleLine(true);
        intervalInput.setTextSize(16);
        intervalInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        styleInput(intervalInput);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(dp(8), 0, dp(8), 0);
        row.addView(intervalInput, ilp);
        TextView il2 = new TextView(this);
        il2.setText("日後が次の期限");
        il2.setTextSize(15);
        il2.setTextColor(TEXT_DARK);
        row.addView(il2);
        card.addView(row);

        // 「前回やった日」: ラベルの下に幅いっぱいの日付フィールド1つ、
        // その下に「まだやってない」チェック (ONでフィールド無効化)
        TextView dl = new TextView(this);
        dl.setText("前回やった日");
        dl.setTextSize(15);
        dl.setTextColor(TEXT_DARK);
        LinearLayout.LayoutParams dllp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dllp.setMargins(0, dp(12), 0, 0);
        dl.setLayoutParams(dllp);
        card.addView(dl);

        formDateLabel = new TextView(this);
        formDateLabel.setTextSize(16);
        formDateLabel.setGravity(Gravity.CENTER_VERTICAL);
        formDateLabel.setPadding(dp(14), dp(12), dp(14), dp(12));
        formDateLabel.setMinHeight(dp(48));
        formDateLabel.setTextColor(TEXT_DARK);
        GradientDrawable fieldBg = roundRect(Color.WHITE, 14);
        fieldBg.setStroke(dp(1), BORDER);
        formDateLabel.setBackground(fieldBg);
        flatten(formDateLabel);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(6), 0, 0);
        formDateLabel.setLayoutParams(flp);
        formDateLabel.setOnClickListener(v -> {
            if (formNeverDone) return;
            long base = formLastDoneDay != null ? formLastDoneDay : Store.todayEpochDay();
            pickDate(base, day -> { formLastDoneDay = day; updateFormDateLabel(); });
        });
        card.addView(formDateLabel);

        formNeverCheck = new CheckBox(this);
        formNeverCheck.setText("まだやってない（目標日は今日になります）");
        formNeverCheck.setTextSize(14);
        formNeverCheck.setTextColor(TEXT_DARK);
        formNeverCheck.setMinHeight(dp(36));
        LinearLayout.LayoutParams nclp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nclp.setMargins(0, dp(4), 0, 0);
        formNeverCheck.setLayoutParams(nclp);
        formNeverCheck.setOnCheckedChangeListener((bv, checked) -> {
            formNeverDone = checked;
            updateFormDateLabel();
        });
        card.addView(formNeverCheck);
        updateFormDateLabel();

        TextView add = btn("追加", true);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(12), 0, 0);
        add.setLayoutParams(alp);
        add.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "タスク名を入力してください", Toast.LENGTH_SHORT).show();
                return;
            }
            int interval;
            try {
                interval = Integer.parseInt(intervalInput.getText().toString().trim());
            } catch (Exception e) {
                Toast.makeText(this, "日数を入力してください", Toast.LENGTH_SHORT).show();
                return;
            }
            if (interval < 1) {
                Toast.makeText(this, "日数は1以上にしてください", Toast.LENGTH_SHORT).show();
                return;
            }
            CycleLogic.TaskData t = new CycleLogic.TaskData();
            t.id = UUID.randomUUID().toString();
            t.name = name;
            t.intervalDays = interval;
            t.updatedAt = System.currentTimeMillis();
            if (!formNeverDone && formLastDoneDay != null) {
                CycleLogic.Completion c = new CycleLogic.Completion();
                c.id = UUID.randomUUID().toString();
                c.dateEpochDay = formLastDoneDay;
                c.recordedAt = System.currentTimeMillis();
                t.completions.add(c);
                t.baseTargetEpochDay = formLastDoneDay + interval;
            } else {
                t.baseTargetEpochDay = Store.todayEpochDay();
            }
            data.tasks.add(t);
            data.taskTombstones.remove(t.id);
            formLastDoneDay = Store.todayEpochDay();
            formNeverDone = false;
            persist();
            render();
            Toast.makeText(this, "「" + name + "」を追加しました", Toast.LENGTH_SHORT).show();
        });
        card.addView(add);
        return card;
    }

    private void updateFormDateLabel() {
        if (formDateLabel == null) return;
        long day = formLastDoneDay != null ? formLastDoneDay : Store.todayEpochDay();
        formDateLabel.setText(formatFullDate(day) + "　▾");
        formDateLabel.setAlpha(formNeverDone ? 0.4f : 1f);
        formDateLabel.setClickable(!formNeverDone);
        if (formNeverCheck != null && formNeverCheck.isChecked() != formNeverDone) {
            formNeverCheck.setChecked(formNeverDone);
        }
    }

    private String formatFullDate(long epochDay) {
        int[] ymd = CycleLogic.civilFromDays(epochDay);
        Calendar c = Calendar.getInstance();
        c.set(ymd[0], ymd[1] - 1, ymd[2]);
        String[] wd = {"日", "月", "火", "水", "木", "金", "土"};
        return ymd[0] + "年" + ymd[1] + "月" + ymd[2] + "日（" + wd[c.get(Calendar.DAY_OF_WEEK) - 1] + "）";
    }

    private LinearLayout syncCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(flatCard(20));
        flatten(card);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(14), 0, 0);
        card.setLayoutParams(clp);

        TextView head = new TextView(this);
        head.setText("設定・同期");
        head.setTextSize(16);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(TEXT_DARK);
        card.addView(head);

        TextView status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(TEXT_MUTED);
        status.setPadding(0, dp(6), 0, 0);
        Uri uri = syncUri();
        status.setText(uri == null
            ? "同期ファイル：未選択（端末内だけに保存されています）\nGoogle Drive 上のファイルを選ぶと端末間で同期できます"
            : "同期ファイル：選択済み\n変更のたびに自動で書き出し、起動時に取り込みます");
        card.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(10), 0, 0);
        row.setLayoutParams(rlp);
        TextView pick = btn("同期ファイルを選ぶ", false);
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_SYNC_OPEN);
        });
        TextView create = btn("同期ファイルを作成", false);
        create.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "cycle-reminder-sync.json");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_SYNC_CREATE);
        });
        row.addView(pick, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp2.setMargins(dp(10), 0, 0, 0);
        row.addView(create, clp2);
        card.addView(row);

        TextView now = btn("今すぐ同期", false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(0, dp(10), 0, 0);
        now.setLayoutParams(nlp);
        now.setOnClickListener(v -> {
            syncFromFile();
            Toast.makeText(this, "同期を確認しました", Toast.LENGTH_SHORT).show();
        });
        card.addView(now);

        TextView note = new TextView(this);
        note.setTextSize(12);
        note.setTextColor(TEXT_MUTED);
        note.setPadding(0, dp(10), 0, 0);
        note.setText("通知は毎日 09:00 に期限のタスクをお知らせします（補助）。本命のリマインダーはホーム画面のウィジェットです。");
        card.addView(note);
        return card;
    }

    // ---------- actions ----------
    private interface DateChosen { void onChosen(long epochDay); }

    private void pickDate(long baseEpochDay, final DateChosen cb) {
        int[] ymd = CycleLogic.civilFromDays(baseEpochDay);
        Calendar cal = Calendar.getInstance();
        cal.set(ymd[0], ymd[1] - 1, ymd[2]);
        DatePickerDialog dlg = new DatePickerDialog(this,
            (view, y, m, d) -> cb.onChosen(CycleLogic.daysFromCivil(y, m + 1, d)),
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH));
        dlg.getDatePicker().setMaxDate(System.currentTimeMillis()); // 未来日は選べない
        dlg.show();
    }

    private void promptComplete(final CycleLogic.TaskData t) {
        new AlertDialog.Builder(this)
            .setTitle("「" + t.name + "」を完了")
            .setItems(new CharSequence[]{"今日完了", "日付を選んで完了"}, (d, which) -> {
                if (which == 0) {
                    addCompletion(t, Store.todayEpochDay());
                } else {
                    Long last = CycleLogic.lastCompletionDay(t);
                    long base = last != null ? last : Store.todayEpochDay();
                    pickDate(base, day -> addCompletion(t, day));
                }
            })
            .setNegativeButton("キャンセル", null)
            .show();
    }

    private void addCompletion(final CycleLogic.TaskData t, long dateEpochDay) {
        final CycleLogic.Completion c = new CycleLogic.Completion();
        c.id = UUID.randomUUID().toString();
        c.dateEpochDay = dateEpochDay;
        c.recordedAt = System.currentTimeMillis();
        t.completions.add(c);
        persist();
        render();
        showUndo("「" + t.name + "」を " + CycleLogic.formatMonthDay(dateEpochDay) + " に完了しました",
            () -> {
                t.completions.remove(c);
                data.completionTombstones.put(c.id, System.currentTimeMillis());
                persist();
                render();
            });
    }

    private Runnable undoAction;
    private void showUndo(String msg, Runnable action) {
        undoAction = action;
        undoLabel.setText(msg);
        // 既存の「元に戻す」ボタンを付け替える
        while (undoBar.getChildCount() > 1) undoBar.removeViewAt(1);
        TextView undoBtn = new TextView(this);
        undoBtn.setText("元に戻す");
        undoBtn.setTextColor(AMBER);
        undoBtn.setTypeface(Typeface.DEFAULT_BOLD);
        undoBtn.setTextSize(14);
        undoBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        undoBtn.setOnClickListener(v -> {
            undoBar.setVisibility(View.GONE);
            if (undoAction != null) undoAction.run();
        });
        undoBar.addView(undoBtn);
        undoBar.setVisibility(View.VISIBLE);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(() -> { if (undoBar != null) undoBar.setVisibility(View.GONE); }, 6000);
    }

    private void showHistory(final CycleLogic.TaskData t) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        scroll.addView(box);

        ArrayList<CycleLogic.Completion> cs = new ArrayList<>(t.completions);
        Collections.sort(cs, new Comparator<CycleLogic.Completion>() {
            @Override public int compare(CycleLogic.Completion a, CycleLogic.Completion b) {
                if (a.dateEpochDay != b.dateEpochDay) return a.dateEpochDay > b.dateEpochDay ? -1 : 1;
                return a.recordedAt > b.recordedAt ? -1 : 1;
            }
        });
        if (cs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("完了記録はまだありません");
            empty.setTextSize(15);
            empty.setTextColor(TEXT_MUTED);
            box.addView(empty);
        }
        final AlertDialog[] holder = new AlertDialog[1];
        for (final CycleLogic.Completion c : cs) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            TextView label = new TextView(this);
            label.setText(CycleLogic.formatMonthDay(c.dateEpochDay) + " に完了");
            label.setTextSize(16);
            label.setTextColor(TEXT_DARK);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView del = smallBtn("削除", true);
            del.setOnClickListener(v -> {
                t.completions.remove(c);
                data.completionTombstones.put(c.id, System.currentTimeMillis());
                persist();
                render();
                if (holder[0] != null) holder[0].dismiss();
                Toast.makeText(this, "完了記録を削除しました（目標日を再計算しました）", Toast.LENGTH_SHORT).show();
            });
            row.addView(del);
            box.addView(row);
        }
        holder[0] = new AlertDialog.Builder(this)
            .setTitle("「" + t.name + "」の完了履歴")
            .setView(scroll)
            .setNegativeButton("閉じる", null)
            .show();
    }

    private void promptEdit(final CycleLogic.TaskData t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText nameInput = new EditText(this);
        nameInput.setText(t.name);
        nameInput.setSingleLine(true);
        nameInput.setHint("タスク名");
        box.addView(nameInput);
        final EditText intervalInput = new EditText(this);
        intervalInput.setText(String.valueOf(t.intervalDays));
        intervalInput.setSingleLine(true);
        intervalInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        intervalInput.setHint("完了日から何日後か");
        box.addView(intervalInput);
        new AlertDialog.Builder(this)
            .setTitle("タスクを編集")
            .setView(box)
            .setPositiveButton("保存", (d, w) -> {
                String name = nameInput.getText().toString().trim();
                int interval;
                try {
                    interval = Integer.parseInt(intervalInput.getText().toString().trim());
                } catch (Exception e) {
                    interval = 0;
                }
                if (name.isEmpty() || interval < 1) {
                    Toast.makeText(this, "名前と1以上の日数を入力してください", Toast.LENGTH_SHORT).show();
                    return;
                }
                t.name = name;
                t.intervalDays = interval;
                t.updatedAt = System.currentTimeMillis();
                persist();
                render();
            })
            .setNegativeButton("キャンセル", null)
            .show();
    }

    private void confirmDeleteTask(final CycleLogic.TaskData t) {
        new AlertDialog.Builder(this)
            .setTitle("タスクを削除")
            .setMessage("「" + t.name + "」とその完了履歴を削除しますか？")
            .setPositiveButton("削除", (d, w) -> {
                data.tasks.remove(t);
                data.taskTombstones.put(t.id, System.currentTimeMillis());
                persist();
                render();
            })
            .setNegativeButton("キャンセル", null)
            .show();
    }

    // ---------- SAF result ----------
    @Override protected void onActivityResult(int req, int res, Intent intentData) {
        super.onActivityResult(req, res, intentData);
        if (res != RESULT_OK || intentData == null || intentData.getData() == null) return;
        if (req != REQ_SYNC_OPEN && req != REQ_SYNC_CREATE) return;
        Uri uri = intentData.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {}
        prefs().edit().putString("syncUri", uri.toString()).apply();
        Toast.makeText(this, "同期ファイルを設定しました", Toast.LENGTH_SHORT).show();
        render();
        if (req == REQ_SYNC_CREATE) {
            writeSyncFile();
        } else {
            syncFromFile();
        }
    }

    // ---------- styling helpers (DailyChecklist と同じフラット方式) ----------
    private static void flatten(View v) {
        v.setStateListAnimator(null);
        v.setElevation(0f);
        v.setTranslationZ(0f);
    }

    private GradientDrawable roundRect(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp((int) radiusDp));
        return g;
    }

    private GradientDrawable flatCard(float radiusDp) {
        GradientDrawable g = roundRect(CARD, radiusDp);
        g.setStroke(dp(1), BORDER);
        return g;
    }

    private Drawable rippleBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable g = roundRect(color, radiusDp);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        int ripple = (color == Color.WHITE || color == CHIP_BG)
            ? Color.argb(38, 0, 0, 0) : Color.argb(64, 255, 255, 255);
        return new RippleDrawable(ColorStateList.valueOf(ripple), g, null);
    }

    private void styleInput(EditText e) {
        e.setTextColor(TEXT_DARK);
        GradientDrawable ib = roundRect(Color.WHITE, 14);
        ib.setStroke(dp(1), BORDER);
        e.setBackground(ib);
        flatten(e);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setMinHeight(dp(48));
    }

    /** タップ可能なピル。Button ではなく TextView (影の発生源を断つため)。 */
    private TextView btn(String text, boolean primary) {
        TextView b = new TextView(this);
        flatten(b);
        b.setText(text);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinHeight(dp(46));
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        if (primary) {
            b.setTextColor(Color.WHITE);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(rippleBg(PRIMARY, 23, 0));
        } else {
            b.setTextColor(TEXT_DARK);
            b.setBackground(rippleBg(Color.WHITE, 23, BORDER));
        }
        return b;
    }

    private TextView smallBtn(String text) { return smallBtn(text, false); }

    private TextView smallBtn(String text, boolean danger) {
        TextView b = new TextView(this);
        flatten(b);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(dp(14), dp(7), dp(14), dp(7));
        b.setTextColor(danger ? DANGER : Color.rgb(55, 71, 79));
        b.setBackground(rippleBg(CHIP_BG, 18, BORDER));
        return b;
    }
}
