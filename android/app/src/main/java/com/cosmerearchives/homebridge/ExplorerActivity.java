package com.cosmerearchives.homebridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.MimeTypeMap;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;

public final class ExplorerActivity extends Activity {
    private static final int INK = 0xff192c43, MUTED = 0xff53667b, BLUE = 0xff1065b5,
        SKY = 0xffe3f1ff, PAPER = 0xfff3f6fa, WHITE = 0xffffffff;
    private static final int HOME = 42;
    private final java.util.concurrent.ExecutorService disk = Executors.newSingleThreadExecutor();
    private final Path root = Environment.getExternalStorageDirectory().toPath();
    private final Deque<Path> back = new ArrayDeque<>(), forward = new ArrayDeque<>();
    private final Set<Path> selected = new LinkedHashSet<>();
    private final ArrayList<Item> items = new ArrayList<>(), visible = new ArrayList<>();
    private List<Path> clipboard = List.of();
    private boolean cycle, scrolling, resumed;
    private boolean cut, extracting, grid, hidden, descending, busy, ready;
    private int sort, version;
    private Path folder = root;
    private SharedPreferences prefs;
    private LinearLayout bar, pins, address, commands;
    private HorizontalScrollView addressScroll, commandScroll;
    private SelectionGrid view;
    private final PhotoPreviews previews = new PhotoPreviews();
    private EditText search;
    private TextView footer, empty;
    private record Item(Path file, String name, boolean directory, long size, long date) {}
    interface Job { void run() throws IOException; }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable surface(int color, int radius) {
        var shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }
    private LinearLayout box(boolean column) {
        var result = new LinearLayout(this);
        result.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!column) result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }
    private TextView text(String value, int size, int color) {
        var v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private TextView action(LinearLayout parent, String title, Runnable click) {
        var v = text(title, 14, BLUE);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(44));
        v.setMinWidth(dp(44));
        v.setPadding(dp(11), 0, dp(11), 0);
        v.setBackgroundResource(android.R.drawable.list_selector_background);
        v.setOnClickListener(button -> { if (!busy) click.run(); });
        parent.addView(v);
        return v;
    }
    private HorizontalScrollView strip(LinearLayout rootView, LinearLayout row, int color) {
        var scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setBackgroundColor(color);
        scroll.addView(row);
        rootView.addView(scroll, -1, -2);
        return scroll;
    }
    private void notice(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getPreferences(0);
        cycle = prefs.getBoolean("cycle", true);
        grid = prefs.getBoolean("grid", false);
        hidden = prefs.getBoolean("hidden", false);
        sort = prefs.getInt("sort", 0);
        descending = prefs.getBoolean("descending", false);
        Path previous = new File(prefs.getString("last", root.toString())).toPath();
        if (previous.startsWith(root) && previous.toFile().isDirectory()) folder = previous;
    }
    private boolean granted() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
            : checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!granted()) { ready = false; welcome(); }
        else if (!ready) { ready = true; layout(); load(); }
        else if (!busy) load();
    }
    private void limited() { startActivity(new Intent(this, MyFilesActivity.class)); }
    private void welcome() {
        var pane = box(true);
        pane.setBackgroundColor(PAPER);
        pane.setPadding(dp(24), dp(36), dp(24), dp(24));
        pane.addView(text("My files", 30, INK));
        var explanation = text("Browse Downloads, Pictures and other shared phone folders in HomeBridge. For direct access, enable All files access in Android settings. Private app storage stays protected.", 16, MUTED);
        explanation.setPadding(0, dp(18), 0, dp(20));
        pane.addView(explanation);
        var enable = action(pane, "Browse phone storage", () -> {
            if (Build.VERSION.SDK_INT < 30) {
                requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
                return;
            }
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                catch (ActivityNotFoundException unavailable) { limited(); }
            }
        });
        enable.setBackground(surface(BLUE, 9));
        enable.setTextColor(WHITE);
        action(pane, "Choose a folder only", this::limited);
        action(pane, "Back to HomeBridge", this::finish);
        var scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.addView(pane);
        setContentView(scroll);
    }
    private void layout() {
        var page = box(true);
        page.setBackgroundColor(PAPER);
        var header = box(false);
        header.setPadding(dp(8), dp(4), dp(8), dp(4));
        var title = text("My files", 23, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        action(header, "HomeBridge", this::finish);
        action(header, "View", this::viewOptions);
        page.addView(header);
        bar = box(false);
        page.addView(bar);
        address = box(false);
        addressScroll = strip(page, address, WHITE);
        pins = box(false);
        strip(page, pins, PAPER);
        commands = box(false);
        commandScroll = strip(page, commands, WHITE);
        view = new SelectionGrid();
        view.setBackgroundColor(WHITE);
        view.setVerticalSpacing(dp(1));
        view.setPadding(dp(6), dp(4), dp(6), dp(4));
        view.setAdapter(adapter);
        view.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView list, int state) { scrolling = state != SCROLL_STATE_IDLE; }
            public void onScroll(AbsListView list, int first, int count, int total) {}
        });
        view.setOnItemClickListener((p, v, i, id) -> {
            if (busy) return;
            Item entry = visible.get(i);
            if (!selected.isEmpty()) toggle(entry.file);
            else if (entry.directory) navigate(entry.file);
            else if (PhoneFiles.archive(entry.name)) archiveOptions(entry.file);
            else open(entry.file);
        });
        view.setOnItemLongClickListener((p, v, i, id) -> {
            if (p.isInTouchMode()) view.begin(i);
            else if (!busy) toggle(visible.get(i).file);
            return true;
        });
        empty = text("", 16, MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(18), dp(12), dp(18), dp(12));
        var content = new FrameLayout(this);
        content.addView(view);
        content.addView(empty);
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        footer = text("", 13, MUTED);
        footer.setPadding(dp(14), dp(10), dp(14), dp(10));
        footer.setMaxLines(2);
        page.addView(footer);
        setContentView(page);
        var prev = action(bar, "←", () -> history(back, forward));
        prev.setContentDescription("Back");
        var next = action(bar, "→", () -> history(forward, back));
        next.setContentDescription("Forward");
        var up = action(bar, "↑", () -> { if (!folder.equals(root)) navigate(folder.getParent()); });
        up.setContentDescription("Up a folder");
        for (var b : new TextView[]{prev, next, up}) b.setTextSize(21);
        search = new EditText(this);
        search.setSingleLine();
        search.setBackground(surface(WHITE, 8));
        search.setHint("Search folder");
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setTextSize(15);
        search.setPadding(dp(12), 0, dp(8), 0);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable value) { selected.clear(); filter(); }
        });
        bar.addView(search, new LinearLayout.LayoutParams(0, dp(40), 1));
        action(bar, "↻", this::load).setContentDescription("Refresh");
    }
    private void history(Deque<Path> source, Deque<Path> destination) {
        if (!source.isEmpty()) { destination.push(folder); folder = source.pop(); search.setText(""); load(); }
    }
    private void navigate(Path dir) {
        if (folder.equals(dir)) return;
        back.push(folder);
        forward.clear();
        folder = dir;
        search.setText("");
        load();
    }
    @Override public void onBackPressed() {
        if (busy) { notice("Wait for this operation to finish."); return; }
        if (!ready) { finish(); return; }
        if (!selected.isEmpty()) { selected.clear(); toolbar(); adapter.notifyDataSetChanged(); }
        else if (search.length() > 0) search.setText("");
        else if (!back.isEmpty()) history(back, forward);
        else if (!folder.equals(root)) { folder = root; load(); }
        else finish();
    }
    private void navigation() {
        bar.getChildAt(0).setAlpha(back.isEmpty() ? .35f : 1);
        bar.getChildAt(1).setAlpha(forward.isEmpty() ? .35f : 1);
        bar.getChildAt(2).setAlpha(folder.equals(root) ? .35f : 1);
        address.removeAllViews();
        action(address, "This phone", () -> navigate(root));
        Path cursor = root;
        if (!folder.equals(root)) for (Path segment : root.relativize(folder)) {
            cursor = cursor.resolve(segment);
            Path dest = cursor;
            address.addView(text("›", 19, MUTED));
            action(address, segment.toString(), () -> navigate(dest)).setTextColor(INK);
        }
        addressScroll.post(() -> addressScroll.fullScroll(View.FOCUS_RIGHT));
        pins.removeAllViews();
        action(pins, "Quick access", this::favorites);
        for (String pinned : new TreeSet<>(prefs.getStringSet("pins", Set.of()))) {
            var dest = new File(pinned).toPath();
            action(pins, "★ " + (dest.equals(root) ? "This phone" : dest.getFileName()), () -> navigate(dest));
        }
        for (String name : new String[]{"Download", "DCIM", "Pictures", "Documents", "Music", "Movies"}) {
            Path dir = root.resolve(name);
            if (dir.toFile().isDirectory()) action(pins, name.equals("Download") ? "Downloads" : name, () -> navigate(dir)).setTextColor(INK);
        }
    }
    private void favorites() {
        var saved = new TreeSet<>(prefs.getStringSet("pins", Set.of()));
        var labels = new ArrayList<String>();
        String key = folder.toString();
        labels.add(saved.contains(key) ? "Unpin this folder" : "Pin this folder");
        labels.add("Choose a folder via Android");
        for (String s : saved) labels.add("This phone / " + root.relativize(new File(s).toPath()));
        new AlertDialog.Builder(this).setTitle("Quick access").setItems(labels.toArray(new String[0]), (dlg, index) -> {
            if (index == 0) {
                if (!saved.add(key)) saved.remove(key);
                prefs.edit().putStringSet("pins", saved).apply();
                navigation();
            } else if (index == 1) limited();
            else navigate(new File(new ArrayList<>(saved).get(index - 2)).toPath());
        }).show();
    }
    private void viewOptions() {
        String[] options = {grid ? "Details view" : "Grid view", "Sort by name", "Sort by type", "Sort by size", "Sort by date modified",
            descending ? "Ascending order" : "Descending order", hidden ? "Hide hidden files" : "Show hidden files",
            cycle ? "Stop cycling folder photos" : "Cycle folder photos"};
        new AlertDialog.Builder(this).setTitle("View and sort").setItems(options, (d, i) -> {
            if (i == 0) grid = !grid;
            else if (i < 5) sort = i - 1;
            else if (i == 5) descending = !descending;
            else if (i == 6) hidden = !hidden;
            else {
                cycle = !cycle;
                prefs.edit().putBoolean("cycle", cycle).apply();
                adapter.notifyDataSetChanged();
                return;
            }
            prefs.edit().putBoolean("grid", grid).putInt("sort", sort).putBoolean("descending", descending)
                .putBoolean("hidden", hidden).apply();
            selected.clear();
            filter();
        }).show();
    }
    private void load() {
        int request = ++version;
        Path dir = folder;
        selected.clear();
        items.clear();
        filter();
        navigation();
        empty.setText("Opening folder…");
        disk.submit(() -> {
            var rows = new ArrayList<Item>();
            try {
                PhoneFiles.checked(root, dir);
                try (var files = Files.newDirectoryStream(dir)) {
                    for (Path file : files) {
                        if (Files.isSymbolicLink(file)) continue;
                        var f = file.toFile();
                        rows.add(new Item(file, f.getName(), f.isDirectory(), f.length(), f.lastModified()));
                    }
                }
                runOnUiThread(() -> {
                    if (isDestroyed() || request != version) return;
                    prefs.edit().putString("last", dir.toString()).apply();
                    items.addAll(rows);
                    filter();
                    view.setSelection(0);
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (request == version) empty.setText("This folder is unavailable or restricted by Android. Go up or choose This phone."); });
            }
        });
    }
    private void filter() {
        view.finishRange();
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        visible.clear();
        for (var item : items) if ((hidden || !item.name.startsWith(".")) && item.name.toLowerCase(Locale.ROOT).contains(q)) visible.add(item);
        Comparator<Item> byName = Comparator.comparing(Item::name, String.CASE_INSENSITIVE_ORDER);
        Comparator<Item> order = switch (sort) {
            case 1 -> Comparator.comparing((Item i) -> extension(i.name));
            case 2 -> Comparator.comparingLong(Item::size);
            case 3 -> Comparator.comparingLong(Item::date);
            default -> byName;
        };
        if (descending) order = order.reversed();
        visible.sort(Comparator.comparing(Item::directory).reversed().thenComparing(order).thenComparing(byName));
        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(q.isEmpty() ? "This folder is empty." : "No matching items in this folder.");
        view.setColumnWidth(dp(118));
        view.setNumColumns(grid ? GridView.AUTO_FIT : 1);
        adapter.notifyDataSetChanged();
        toolbar();
    }
    private void toggle(Path file) {
        if (!selected.add(file)) selected.remove(file);
        toolbar();
        adapter.notifyDataSetChanged();
    }
    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
    private final class SelectionGrid extends GridView {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private DragRange<Path> range;
        private float x, y, startX, startY;
        private boolean dragging;
        private long lastFrame;

        SelectionGrid() { super(ExplorerActivity.this); }

        void begin(int position) {
            if (busy || position >= visible.size()) return;
            range = new DragRange<>(selected, i -> visible.get(i).file, position);
            dragging = false;
            startX = x;
            startY = y;
            requestDisallowInterceptTouchEvent(true);
            repaintSelection();
            toolbar();
        }

        private void repaintSelection() {
            for (int i = 0; i < getChildCount(); i++) {
                int index = getFirstVisiblePosition() + i;
                if (index < visible.size()) mark(getChildAt(i), visible.get(index));
            }
            footer.setText(selected.size() + " selected  ·  Drag to the edge to scroll");
        }

        private void extend() {
            if (range == null || getChildCount() == 0) return;
            // Use the nearest visible tile in row gaps, padding and short final rows.
            int nearest = -1;
            float best = Float.MAX_VALUE;
            for (int i = 0; i < getChildCount(); i++) {
                View tile = getChildAt(i);
                if (tile.getBottom() <= getPaddingTop() || tile.getTop() >= getHeight() - getPaddingBottom()) continue;
                float dx = Math.max(0f, Math.max(tile.getLeft() - x, x - tile.getRight()));
                float dy = Math.max(0f, Math.max(tile.getTop() - y, y - tile.getBottom()));
                float score = dy * (getWidth() + 1f) + dx;
                if (score < best) { best = score; nearest = getFirstVisiblePosition() + i; }
            }
            if (nearest >= 0 && nearest < visible.size() && range.extend(nearest)) repaintSelection();
        }

        private final Runnable scrollEdge = new Runnable() {
            @Override public void run() {
                if (range == null || !dragging || !isAttachedToWindow()) return;
                float speed = DragRange.edgeSpeed(y, getHeight(), dp(72));
                int direction = speed < 0 ? -1 : 1;
                if (speed == 0 || !canScrollVertically(direction)) return;
                long now = SystemClock.uptimeMillis();
                long elapsed = Math.min(40, Math.max(1, now - lastFrame));
                lastFrame = now;
                scrollListBy(direction * Math.max(1, Math.round(Math.abs(speed) * dp(850) * elapsed / 1000f)));
                extend();
                postOnAnimation(this);
            }
        };

        void finishRange() {
            removeCallbacks(scrollEdge);
            if (range == null) return;
            range = null;
            dragging = false;
            requestDisallowInterceptTouchEvent(false);
            toolbar();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            x = event.getX();
            y = event.getY();
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) finishRange();
            if (range == null) return super.dispatchTouchEvent(event);
            if (action == MotionEvent.ACTION_MOVE) {
                if (!dragging && Math.hypot(x - startX, y - startY) > slop) {
                    dragging = true;
                    lastFrame = SystemClock.uptimeMillis();
                }
                if (dragging) {
                    extend();
                    removeCallbacks(scrollEdge);
                    postOnAnimation(scrollEdge);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                if (action == MotionEvent.ACTION_UP && dragging) extend();
                finishRange();
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
    }

    private void mark(View row, Item item) {
        boolean marked = selected.contains(item.file);
        row.setBackground(surface(marked ? SKY : WHITE, 8));
        row.setSelected(marked);
        var check = (TextView)row.getTag();
        check.setVisibility(grid && !marked ? View.INVISIBLE : View.VISIBLE);
        check.setText(grid ? "✓" : marked ? "☑" : "☐");
        check.setTextColor(grid ? WHITE : marked ? BLUE : MUTED);
        check.setContentDescription((marked ? "Deselect " : "Select ") + item.name);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return visible.size(); }
        public Item getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View old, ViewGroup parent) {
            Item item = getItem(i);
            var row = box(grid);
            row.setPadding(dp(8), dp(7), dp(8), dp(7));
            row.setGravity(grid ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
            var tile = new FrameLayout(ExplorerActivity.this);
            var icon = new FileIcon(item);
            int size = dp(grid ? 96 : 44);
            int iconSize = item.directory ? size : dp(grid ? 54 : 38);
            tile.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
            String ext = extension(item.name);
            boolean video = !item.directory && PreviewFiles.video(ext);
            if (item.directory || video || PreviewFiles.photo(ext)) {
                var image = new ImageView(ExplorerActivity.this);
                image.setBackground(surface(Color.TRANSPARENT, item.directory ? 3 : 7));
                image.setClipToOutline(true);
                image.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                var placement = new FrameLayout.LayoutParams(-1, -1);
                if (item.directory) placement.setMargins(size/10, size/3, size/10, size/5);
                tile.addView(image, placement);
                previews.bind(image, item.file, item.date, item.size, size, video, item.directory,
                    item.directory && grid && cycle, rotating -> resumed && !busy && !scrolling
                        && (!rotating || selected.isEmpty()) && view.range == null && hasWindowFocus());
                if (video) {
                    var play = text("▶", grid ? 14 : 10, WHITE);
                    play.setGravity(Gravity.CENTER);
                    play.setBackground(surface(0xbb142333, 14));
                    int diameter = dp(grid ? 26 : 16);
                    var badge = new FrameLayout.LayoutParams(diameter, diameter, Gravity.BOTTOM | Gravity.START);
                    badge.setMargins(dp(3), 0, 0, dp(3));
                    tile.addView(play, badge);
                }
            }
            row.addView(tile, size, size);
            var captions = box(true);
            captions.setPadding(dp(8), 0, dp(6), 0);
            var name = text(item.name, 15, INK);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (grid) name.setGravity(Gravity.CENTER);
            captions.addView(name);
            if (!grid) {
                String detail = item.directory ? "Folder" : android.text.format.Formatter.formatFileSize(ExplorerActivity.this, item.size);
                if (item.date > 0) detail += "  ·  " + java.text.DateFormat.getDateTimeInstance(3, 3).format(new Date(item.date));
                captions.addView(text(detail, 12, MUTED));
            }
            if (grid) row.addView(captions, -1, dp(46));
            else row.addView(captions, new LinearLayout.LayoutParams(0, -2, 1));
            var check = text("", grid ? 16 : 22, BLUE);
            check.setGravity(Gravity.CENTER);
            if (grid) {
                check.setBackground(surface(BLUE, 14));
                var badge = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP | Gravity.END);
                badge.setMargins(dp(4), dp(4), dp(4), dp(4));
                tile.addView(check, badge);
            } else {
                check.setOnClickListener(v -> { if (!busy) toggle(item.file); });
                row.addView(check, dp(44), dp(44));
            }
            row.setTag(check);
            mark(row, item);
            return row;
        }
    };

    private final class FileIcon extends View {
        final Item item;
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        FileIcon(Item item) { super(ExplorerActivity.this); this.item = item; }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth()/48f, getHeight()/48f);
            if (item.directory) {
                pen.setColor(0xffdb941b);
                c.drawRoundRect(2, 7, 22, 19, 4, 4, pen);
                c.drawRoundRect(2, 11, 46, 41, 4, 4, pen);
                pen.setColor(0xffffe7a3);
                c.drawRoundRect(5, 14, 43, 30, 2, 2, pen);
                pen.setColor(0xffffc94e);
                c.drawRoundRect(2, 17, 46, 41, 4, 4, pen);
                return;
            }
            pen.setColor(0xffdae4ef);
            c.drawRoundRect(7, 2, 41, 46, 4, 4, pen);
            String ext = extension(item.name);
            pen.setColor(switch (ext) {
                case "zip","rar","7z" -> 0xff7456ac;
                case "pdf" -> 0xffbd4541;
                case "jpg","jpeg","webp","png","gif","heic" -> 0xff108269;
                case "mp4","mov","mkv","mp3","wav" -> 0xffad4a82;
                default -> BLUE;
            });
            c.drawRoundRect(3, 19, 45, 39, 4, 4, pen);
            pen.setTypeface(Typeface.DEFAULT_BOLD);
            pen.setTextSize(11);
            pen.setTextAlign(Paint.Align.CENTER);
            pen.setColor(WHITE);
            c.drawText(ext.isEmpty() ? "FILE" : ext.substring(0, Math.min(4, ext.length())).toUpperCase(Locale.ROOT), 24, 33, pen);
        }
    }

    private void toolbar() {
        commands.removeAllViews();
        if (busy) return;
        if (selected.isEmpty()) {
            if (!clipboard.isEmpty()) {
                action(commands, extracting ? "Extract here" : "Paste (" + clipboard.size() + ")", this::paste);
                action(commands, "Cancel", () -> { clipboard = List.of(); toolbar(); });
            }
            action(commands, "+ New folder", () -> nameDialog(null));
            action(commands, "Select all", () -> {
                for (Item item : visible) selected.add(item.file);
                adapter.notifyDataSetChanged();
                toolbar();
            });
            action(commands, "Pin / unpin", this::favorites);
            action(commands, "Folder picker", this::limited);
        } else {
            Path single = selected.size() == 1 ? selected.iterator().next() : null;
            boolean files = selected.stream().noneMatch(f -> f.toFile().isDirectory());
            if (single != null && files && PhoneFiles.archive(single.getFileName().toString()))
                action(commands, "Extract", () -> archiveOptions(single));
            if (files) action(commands, "Send to PC", () -> share(true));
            action(commands, "Copy", () -> stage(false));
            action(commands, "Cut", () -> stage(true));
            if (single != null) action(commands, "Rename", () -> nameDialog(single));
            if (files) action(commands, "Share", () -> share(false));
            action(commands, "Delete", this::remove).setTextColor(0xffae3434);
            action(commands, "Clear", () -> { selected.clear(); adapter.notifyDataSetChanged(); toolbar(); });
        }
        commandScroll.scrollTo(0, 0);
        footer.setText(!selected.isEmpty() ? selected.size() + " selected  ·  Swipe commands for more"
            : !clipboard.isEmpty() ? "Open a destination folder, then tap " + (extracting ? "Extract here" : "Paste")
            : visible.size() + " items  ·  Hold and drag to select  ·  " + android.text.format.Formatter.formatShortFileSize(this, root.toFile().getUsableSpace()) + " free");
    }

    private void stage(boolean move) {
        clipboard = List.copyOf(selected);
        extracting = false;
        cut = move;
        selected.clear();
        toolbar();
        adapter.notifyDataSetChanged();
    }
    private void paste() {
        Path dest = folder;
        var files = clipboard;
        if (extracting) { extract(files.get(0), dest); return; }
        boolean move = cut;
        runJob(move ? "Moving…" : "Copying…", () -> {
            for (Path file : files) PhoneFiles.transfer(root, file, dest, move);
        }, () -> { clipboard = List.of(); notice(move ? "Moved" : "Copied"); });
    }
    private void remove() {
        var files = List.copyOf(selected);
        var message = new StringBuilder("Permanently delete these items and all folder contents? This cannot be undone.\n");
        for (var path : files) message.append("\n").append(path.getFileName());
        new AlertDialog.Builder(this).setTitle("Delete " + files.size() + " items?").setMessage(message)
            .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, i) ->
                runJob("Deleting…", () -> { for (Path file : files) PhoneFiles.delete(root, file); }, () -> notice("Deleted"))).show();
    }
    private void nameDialog(Path original) {
        var field = new EditText(this);
        field.setSingleLine(true);
        if (original != null) field.setText(original.getFileName().toString());
        var parent = folder;
        new AlertDialog.Builder(this).setTitle(original == null ? "New folder" : "Rename").setView(field)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", (d, i) -> {
                String name = field.getText().toString().trim();
                runJob("Saving…", () -> {
                    Path target = PhoneFiles.unused(PhoneFiles.checked(root, parent), name);
                    if (original == null) Files.createDirectory(target);
                    else Files.move(PhoneFiles.checked(root, original), target);
                }, () -> {});
            }).show();
    }
    private void archiveOptions(Path file) {
        new AlertDialog.Builder(this).setTitle(file.getFileName().toString())
            .setItems(new String[]{"Extract into a new folder here", "Extract to another folder…", "Open with another app"}, (d, i) -> {
                if (i == 0) extract(file, folder);
                else if (i == 1) {
                    selected.clear();
                    clipboard = List.of(file);
                    extracting = true;
                    toolbar();
                    adapter.notifyDataSetChanged();
                } else open(file);
            }).setNegativeButton("Cancel", null).show();
    }
    private void extract(Path source, Path dest) {
        String name = source.getFileName().toString();
        String stem = name.substring(0, name.lastIndexOf('.'));
        var field = new EditText(this);
        field.setSingleLine(true);
        field.setText(stem.isBlank() ? "Extracted" : stem);
        String initial = field.getText().toString();
        String option = initial;
        for (int i = 2; i < 100 && Files.exists(dest.resolve(option)); i++) option = initial + " (" + i + ")";
        field.setText(option);
        new AlertDialog.Builder(this).setTitle("Extract to new folder").setMessage("This phone / " + root.relativize(dest))
            .setView(field).setNegativeButton("Cancel", null).setPositiveButton("Extract", (d, i) -> {
                String target = field.getText().toString().trim();
                runJob("Extracting…", () -> {
                    var directory = PhoneFiles.unused(PhoneFiles.checked(root, dest), target);
                    ArchiveExtractor.extract(PhoneFiles.checked(root, source), directory,
                        message -> runOnUiThread(() -> footer.setText(message)));
                }, () -> {
                    clipboard = List.of();
                    back.push(folder);
                    forward.clear();
                    folder = dest.resolve(target);
                    search.setText("");
                    notice("Extraction complete");
                });
            }).show();
    }

    private void runJob(String message, Job job, Runnable success) {
        if (busy) return;
        busy = true;
        search.setEnabled(false);
        commands.removeAllViews();
        footer.setText(message);
        disk.submit(() -> {
            String failure = null;
            try { job.run(); }
            catch (me.zhanghai.android.libarchive.ArchiveException e) {
                failure = "Cannot unpack this archive. It may be damaged, encrypted, split or use an unsupported compression method.";
            } catch (Exception | LinkageError e) {
                failure = e.getMessage() == null ? "Operation failed. Check available storage and permissions." : e.getMessage();
            }
            String problem = failure;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                search.setEnabled(true);
                if (!ready) return;
                if (problem == null) success.run();
                else new AlertDialog.Builder(this).setTitle("Could not finish").setMessage(problem)
                    .setPositiveButton("OK", null).show();
                load();
            });
        });
    }
    private Uri uri(Path path) throws IOException {
        return FileProvider.getUriForFile(this, getPackageName() + ".updates", PhoneFiles.checked(root, path).toFile());
    }
    private void open(Path file) {
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(file.getFileName().toString()));
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), type == null ? "*/*" : type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { notice("No app could open this file."); }
    }
    private void share(boolean pc) {
        if (selected.size() > 2000) { notice("Select up to 2,000 files."); return; }
        try {
            var files = new ArrayList<Uri>();
            for (var path : selected) files.add(uri(path));
            var intent = new Intent(files.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (files.size() == 1) intent.putExtra(Intent.EXTRA_STREAM, files.get(0));
            else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, files);
            var clip = ClipData.newRawUri("HomeBridge", files.get(0));
            for (int i = 1; i < files.size(); i++) clip.addItem(new ClipData.Item(files.get(i)));
            intent.setClipData(clip);
            if (pc) startActivityForResult(intent.setClass(this, MainActivity.class), HOME);
            else startActivity(Intent.createChooser(intent, "Share files"));
        } catch (Exception e) { notice("Could not share this selection. Try fewer files."); }
    }
    @Override protected void onPause() {
        if (view != null) view.finishRange();
        resumed = false;
        super.onPause();
    }
    @Override protected void onDestroy() { previews.close(); disk.shutdownNow(); super.onDestroy(); }
}
