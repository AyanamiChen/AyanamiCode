package com.cbuddy.mobile;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 目录选择器：直接在 /sdcard 上浏览真实路径（不用 SAF，因为 node 需要真实文件路径）。
 * 只列可读目录，隐藏项忽略。
 */
public final class DirPicker {

    public interface Callback {
        void onPicked(File dir);
    }

    private DirPicker() {
    }

    public static void show(Context ctx, File start, Callback cb) {
        final Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final Context c = ctx;

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF12161C);
        int pad = dp(c, 18);
        root.setPadding(pad, pad, pad, dp(c, 12));

        TextView title = new TextView(c);
        title.setText("选择工作目录");
        title.setTextColor(0xFFF2F5F9);
        title.setTextSize(16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        final TextView path = new TextView(c);
        path.setTextColor(0xFF8A94A6);
        path.setTextSize(11);
        path.setPadding(0, dp(c, 6), 0, dp(c, 10));
        root.addView(path);

        final ListView list = new ListView(c);
        list.setDivider(null);
        list.setDividerHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 320));
        root.addView(list, lp);

        final List<File> entries = new ArrayList<>();
        final BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return entries.size();
            }

            @Override
            public Object getItem(int position) {
                return entries.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = new TextView(c);
                File f = entries.get(position);
                tv.setText("▸  " + f.getName());
                tv.setTextColor(0xFFC7D0DE);
                tv.setTextSize(13.5f);
                tv.setPadding(0, dp(c, 12), 0, dp(c, 12));
                return tv;
            }
        };
        list.setAdapter(adapter);

        final File[] current = new File[1];

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                path.setText(current[0].getAbsolutePath());
                entries.clear();
                File[] subs = current[0].listFiles();
                if (subs != null) {
                    Arrays.sort(subs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                    for (File f : subs) {
                        if (f.isDirectory() && !f.getName().startsWith(".") && f.canRead()) {
                            entries.add(f);
                        }
                    }
                }
                adapter.notifyDataSetChanged();
            }
        };

        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            File f = entries.get(position);
            current[0] = f;
            refresh.run();
        });

        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, dp(c, 10), 0, 0);

        TextView up = chip(c, "上级");
        TextView mk = chip(c, "新建");
        TextView cancel = chip(c, "取消");
        TextView ok = chip(c, "用此目录");
        ok.setTextColor(0xFF0B0D10);
        ok.setBackgroundResource(R.drawable.bg_primary);

        LinearLayout.LayoutParams wrap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 40));
        wrap.rightMargin = dp(c, 8);
        actions.addView(up, wrap);
        actions.addView(mk, wrap);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(c, 40), 1f);
        actions.addView(new View(c), sp);
        actions.addView(cancel, wrap);
        actions.addView(ok, wrap);
        root.addView(actions);

        current[0] = (start != null && start.isDirectory()) ? start : android.os.Environment.getExternalStorageDirectory();
        refresh.run();

        up.setOnClickListener(v -> {
            File parent = current[0].getParentFile();
            if (parent != null && parent.canRead()) {
                current[0] = parent;
                refresh.run();
            }
        });

        mk.setOnClickListener(v -> {
            final EditText input = new EditText(c);
            input.setHint("文件夹名称");
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setTextColor(0xFFF2F5F9);
            input.setHintTextColor(0xFF4E5666);
            new AlertDialog.Builder(c)
                    .setTitle("新建文件夹")
                    .setView(input)
                    .setPositiveButton("创建", (d, w) -> {
                        String name = input.getText().toString().trim();
                        if (name.isEmpty()) {
                            return;
                        }
                        File dir = new File(current[0], name);
                        if (dir.isDirectory() || dir.mkdirs()) {
                            current[0] = dir;
                            refresh.run();
                        } else {
                            Toast.makeText(c, "创建失败（没有写权限？）", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });

        cancel.setOnClickListener(v -> dialog.dismiss());
        ok.setOnClickListener(v -> {
            cb.onPicked(current[0]);
            dialog.dismiss();
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF12161C));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
        }
        dialog.show();
        if (w != null) {
            w.setLayout((int) (c.getResources().getDisplayMetrics().widthPixels * 0.92f),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private static TextView chip(Context c, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        tv.setTextColor(0xFFC7D0DE);
        tv.setBackgroundResource(R.drawable.bg_ghost);
        return tv;
    }

    private static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }
}
