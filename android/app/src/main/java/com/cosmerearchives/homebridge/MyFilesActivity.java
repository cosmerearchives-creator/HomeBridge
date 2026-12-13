package com.cosmerearchives.homebridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executors;

public final class MyFilesActivity extends Activity {
    private static final int TREE = 10, SEND = 11, PICK = 12;
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private record Entry(Uri uri, String name, String mime, long size) {
        boolean folder() { return Document.MIME_TYPE_DIR.equals(mime); }
    }
    private final ArrayList<Entry> path = new ArrayList<>();
    private final LinkedHashSet<Uri> selected = new LinkedHashSet<>();
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private Uri tree;
    private ListView list;
    private TextView location, summary;
    private Button up, send, share;
    private int generation;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size) {
        var v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(0xff28231e);
        v.setPadding(dp(6), dp(8), dp(6), dp(8));
        return v;
    }
    private Button button(String title, Runnable action) {
        var b = new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setTextColor(0xffffffff);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff685b85));
        b.setOnClickListener(v -> action.run());
        return b;
    }
    private LinearLayout row(View... views) {
        var bar = new LinearLayout(this);
        for (var v : views) bar.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        return bar;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff4efdf);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(row(text("My files", 24), button("Open folder", () -> pick(true))));
        up = button("Up", this::goUp);
        root.addView(row(up, button("New folder", () -> edit(null)), button("Pick files", () -> pick(false))));
        location = text("", 16);
        location.setMaxLines(2);
        root.addView(location);
        list = new ListView(this);
        list.setBackgroundColor(0xfffcfaf5);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        summary = text("", 14);
        root.addView(summary);
        send = button("Send to PC", () -> shareFiles(new ArrayList<>(selected), true));
        share = button("Share", () -> shareFiles(new ArrayList<>(selected), false));
        root.addView(row(send, share, button("Clear", () -> { selected.clear(); update(); })));
        setContentView(root);
        String last = getPreferences(0).getString("tree", null);
        if (last != null) open(Uri.parse(last));
        else {
            location.setText("Open a folder to browse it, or pick files to send directly.");
            update();
        }
    }

    private void pick(boolean folder) {
        var intent = folder ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(READ | WRITE | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            : new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(READ);
        try { startActivityForResult(intent, folder ? TREE : PICK); }
        catch (ActivityNotFoundException e) { notice("System file picker unavailable."); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) return;
        if (request == SEND) { selected.clear(); update(); return; }
        if (data == null) return;
        if (request == PICK) { shareFiles(new ArrayList<>(SharedFiles.read(data)), true); return; }
        if (request != TREE || data.getData() == null) return;
        var uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, data.getFlags() & (READ | WRITE));
            getPreferences(0).edit().putString("tree", uri.toString()).apply();
            if (tree != null && !tree.equals(uri)) {
                for (var grant : getContentResolver().getPersistedUriPermissions())
                    if (tree.equals(grant.getUri())) getContentResolver().releasePersistableUriPermission(tree,
                        (grant.isReadPermission() ? READ : 0) | (grant.isWritePermission() ? WRITE : 0));
            }
        } catch (SecurityException e) { notice("Folder access may only last for this session."); }
        open(uri);
    }
    private void open(Uri uri) {
        tree = uri;
        String id = DocumentsContract.getTreeDocumentId(uri);
        path.clear();
        path.add(new Entry(DocumentsContract.buildDocumentUriUsingTree(uri, id),
            id.substring(id.lastIndexOf('/') + 1), Document.MIME_TYPE_DIR, 0));
        load();
    }
    private Entry current() { return path.get(path.size() - 1); }
    private void goUp() {
        if (path.size() > 1) { path.remove(path.size() - 1); load(); }
    }
    @Override public void onBackPressed() {
        if (path.size() > 1) goUp(); else super.onBackPressed();
    }
    private void notice(String msg) { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); }
    private void update() {
        up.setEnabled(path.size() > 1);
        send.setEnabled(!selected.isEmpty());
        share.setEnabled(!selected.isEmpty());
        send.setAlpha(send.isEnabled() ? 1f : .55f);
        share.setAlpha(send.getAlpha());
        summary.setText(selected.isEmpty() ? "Tap files to select. Hold to open or rename." : selected.size() + " selected");
        list.invalidateViews();
    }
    private void load() {
        int version = ++generation;
        selected.clear();
        list.setAdapter(null);
        update();
        location.setText("Opening folder…");
        var root = tree;
        var children = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getDocumentId(current().uri));
        worker.submit(() -> {
            String[] fields = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
            var rows = new ArrayList<Entry>();
            try (var cursor = getContentResolver().query(children, fields, null, null, null)) {
                if (cursor == null) throw new IllegalStateException();
                int id = cursor.getColumnIndexOrThrow(fields[0]), name = cursor.getColumnIndexOrThrow(fields[1]);
                int mime = cursor.getColumnIndexOrThrow(fields[2]), size = cursor.getColumnIndex(fields[3]);
                while (cursor.moveToNext()) {
                    if (cursor.isNull(id) || cursor.isNull(name)) continue;
                    rows.add(new Entry(DocumentsContract.buildDocumentUriUsingTree(root, cursor.getString(id)),
                        cursor.getString(name), cursor.getString(mime), size < 0 || cursor.isNull(size) ? -1 : cursor.getLong(size)));
                }
                rows.sort(Comparator.comparing(Entry::folder).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER));
                runOnUiThread(() -> { if (!isDestroyed() && generation == version) show(rows); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (generation == version) location.setText("Cannot read this folder. Choose Open folder to grant access."); });
            }
        });
    }
    private void show(List<Entry> rows) {
        location.setText(String.join(" / ", path.stream().map(Entry::name).toArray(String[]::new))
            + (rows.isEmpty() ? " · Empty folder" : ""));
        list.setAdapter(new ArrayAdapter<Entry>(this, android.R.layout.simple_list_item_1, rows) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                Entry item = getItem(position);
                var line = recycled instanceof TextView t ? t : text("", 16);
                boolean checked = selected.contains(item.uri);
                String size = item.size < 0 ? "" : "  ·  " + android.text.format.Formatter.formatFileSize(MyFilesActivity.this, item.size);
                line.setText(item.folder() ? "Folder  ›  " + item.name : (checked ? "☑  " : "☐  ") + item.name + size);
                line.setMinHeight(dp(52));
                line.setGravity(android.view.Gravity.CENTER_VERTICAL);
                line.setBackgroundColor(checked ? 0xffe7e1f2 : 0xfffcfaf5);
                return line;
            }
        });
        list.setOnItemClickListener((parent, view, i, id) -> {
            Entry item = rows.get(i);
            if (item.folder()) { path.add(item); load(); return; }
            if (!selected.add(item.uri)) selected.remove(item.uri);
            update();
        });
        list.setOnItemLongClickListener((parent, view, i, id) -> {
            var item = rows.get(i);
            String[] actions = item.folder() ? new String[]{"Rename"} : new String[]{"Rename", "Open", "Send to PC", "Share"};
            new AlertDialog.Builder(this).setTitle(item.name).setItems(actions, (d, which) -> {
                if (which == 0) edit(item);
                else if (which == 1) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, item.mime).addFlags(READ)); }
                    catch (RuntimeException e) { notice("No app could open this file."); }
                } else shareFiles(new ArrayList<>(List.of(item.uri)), which == 2);
            }).show();
            return true;
        });
    }

    private void edit(Entry item) {
        if (path.isEmpty()) { pick(true); return; }
        var parent = current().uri;
        var field = new EditText(this);
        field.setSingleLine(true);
        if (item != null) field.setText(item.name);
        new AlertDialog.Builder(this).setTitle(item == null ? "New folder" : "Rename " + item.name)
            .setView(field).setNegativeButton("Cancel", null).setPositiveButton("Save", (d, w) -> {
                var name = field.getText().toString().trim();
                if (name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("/") || name.indexOf(92) >= 0) {
                    notice("Choose a valid name."); return;
                }
                worker.submit(() -> {
                    try {
                        var saved = item == null ? DocumentsContract.createDocument(getContentResolver(), parent, Document.MIME_TYPE_DIR, name)
                            : DocumentsContract.renameDocument(getContentResolver(), item.uri, name);
                        if (saved == null) throw new IllegalStateException();
                        runOnUiThread(() -> { if (!isDestroyed() && current().uri.equals(parent)) load(); });
                    } catch (Exception e) { runOnUiThread(() -> notice("Could not save. Check write access and the name.")); }
                });
            }).show();
    }

    private void shareFiles(ArrayList<Uri> files, boolean pc) {
        if (files.isEmpty()) { notice("Select files first."); return; }
        var intent = new Intent(files.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
            .setType("*/*").addFlags(READ);
        if (files.size() == 1) intent.putExtra(Intent.EXTRA_STREAM, files.get(0));
        else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, files);
        var clip = ClipData.newRawUri("HomeBridge", files.get(0));
        for (int i = 1; i < files.size(); i++) clip.addItem(new ClipData.Item(files.get(i)));
        intent.setClipData(clip);
        try {
            if (pc) startActivityForResult(intent.setClass(this, MainActivity.class), SEND);
            else startActivity(Intent.createChooser(intent, "Share files"));
        } catch (RuntimeException e) { notice("Could not share this selection. Try fewer files."); }
    }
    @Override protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
}
