package com.proog128.sharedphotos;

import android.app.AlertDialog;
import android.app.LoaderManager;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.Loader;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.http.HttpResponseCache;
import android.os.Bundle;
import android.os.Parcelable;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.TextWatcher;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.proog128.sharedphotos.filesystem.IFilesystem;
import com.proog128.sharedphotos.filesystem.IFilesystemService;
import com.proog128.sharedphotos.filesystem.IFilesystemServiceListener;
import com.proog128.sharedphotos.filesystem.IPath;
import com.proog128.sharedphotos.filesystem.cache.CachedFilesystemFactory;
import com.proog128.sharedphotos.filesystem.dlna.DlnaFactory;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public class SharedPhotosActivity extends AppCompatActivity implements LoaderManager.LoaderCallbacks<LoaderResult>,IFilesystemServiceListener, AdapterView.OnItemClickListener {
    private GridView gridView_;
    private ImageAdapter adapter_;
    private ProgressBar progress_;
    private View searchBar_;
    private EditText searchField_;

    private CachedFilesystemFactory fsFactory_;
    private IFilesystemService fsService_;
    private IFilesystem fs_;

    private IPath currentPath_;
    private Map<String, Parcelable> state_ = new HashMap<>();

    private boolean isTV;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        supportRequestWindowFeature(Window.FEATURE_INDETERMINATE_PROGRESS);

        UiModeManager uiModeManager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        isTV = uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;

        getLoaderManager(); // Must be called in onCreate to create LoaderManager.

        setContentView(R.layout.activity_sharedphotos);

        gridView_ = (GridView) findViewById(R.id.gridview);
        adapter_ = new ImageAdapter(getApplicationContext());

        progress_ = (ProgressBar) findViewById(R.id.progress);

        searchBar_ = findViewById(R.id.search_bar);
        searchField_ = (EditText) findViewById(R.id.search_text);

        // Android 15+ enforces edge-to-edge; AppCompat can then place the
        // content frame behind the status/action bar. Keep the content padded
        // clear of the header. Insets often arrive after the first layout
        // pass, so re-evaluate on every layout instead of measuring once.
        fixHeaderOverlap();
        searchField_.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter_.setFilter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        gridView_.setAdapter(adapter_);

        gridView_.setOnItemClickListener(this);

        // Android 16's predictive back gesture no longer calls onBackPressed(),
        // so folder navigation is handled through OnBackPressedDispatcher.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                navigateUp();
            }
        });

        if(savedInstanceState != null) {
            Object path = savedInstanceState.getSerializable("path");
            if (path != null) {
                currentPath_ = (IPath) path;
            }
        }

        try {
            long httpCacheSize = 100 * 1024 * 1024; // 100 MiB
            File httpCacheDir = new File(getExternalCacheDir(), "http");
            HttpResponseCache.install(httpCacheDir, httpCacheSize);
        } catch (IOException e) {

        }

        DlnaFactory dlnaFactory = new DlnaFactory();
        IFilesystemService dlnaService = dlnaFactory.init(getApplicationContext(), this);
        fsFactory_ = new CachedFilesystemFactory();
        fsService_ = fsFactory_.init(dlnaService);
        fsService_.start(this);
    }

    @Override
    protected void onDestroy() {
        getLoaderManager().destroyLoader(0);
        fsService_.stop();

        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        float size = Float.parseFloat(prefs.getString(SettingsActivity.KEY_PREF_THUMBNAIL_SIZE, "1.0"));
        gridView_.setColumnWidth((int) (getApplicationContext().getResources().getDimension(R.dimen.width) * size));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putSerializable("path", currentPath_);

        super.onSaveInstanceState(outState);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate the menu items for use in the action bar
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.activity_sharedphotos_menu, menu);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem search = menu.findItem(R.id.action_search);
        if(search != null) {
            boolean atDeviceRoot = fs_ == null || currentPath_ == null ||
                                   currentPath_.equals(fs_.getRootPath());
            search.setVisible(!atDeviceRoot);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        // Handle presses on the action bar items
        int id = item.getItemId();
        if (id == R.id.action_settings) {
            openSettingsDialog();
            return true;
        } else if (id == R.id.action_info) {
            openInfoDialog();
            return true;
        } else if (id == R.id.action_search) {
            toggleFilter();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // Safety net for devices where AppCompat does not inset the content frame
    // below the action bar (the bar then covers the top of the content).
    // Measures the actual overlap and pads it away; a no-op when layout is fine.
    private void fixHeaderOverlap() {
        final View root = findViewById(R.id.content);
        final View bar = findByClassName(getWindow().getDecorView(),
                "androidx.appcompat.widget.ActionBarContainer");
        if (root == null || bar == null) {
            return;
        }

        View.OnLayoutChangeListener reapply = new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                applyHeaderPadding(root, bar);
            }
        };
        root.addOnLayoutChangeListener(reapply);
        bar.addOnLayoutChangeListener(reapply);
        applyHeaderPadding(root, bar);
    }

    private void applyHeaderPadding(View root, View bar) {
        int top = 0;
        if (bar.getVisibility() == View.VISIBLE) {
            int[] barPos = new int[2];
            int[] rootPos = new int[2];
            bar.getLocationOnScreen(barPos);
            root.getLocationOnScreen(rootPos);

            int overlap = (barPos[1] + bar.getHeight()) - rootPos[1];
            if (overlap > 0) {
                top = overlap;
            }
        }

        // Padding does not move the root itself, so recomputation converges.
        if (root.getPaddingTop() != top) {
            root.setPadding(root.getPaddingLeft(), top,
                    root.getPaddingRight(), root.getPaddingBottom());
        }
    }

    private static View findByClassName(View view, String className) {
        if (view.getClass().getName().equals(className)) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByClassName(group.getChildAt(i), className);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // The filter input occupies a second row in the header, doubling its height.
    // Tapping the search button shows or hides that row.
    private void toggleFilter() {
        if(searchBar_.getVisibility() == View.VISIBLE) {
            hideFilter();
        } else {
            showFilter();
        }
    }

    private void showFilter() {
        searchBar_.setVisibility(View.VISIBLE);
        searchField_.requestFocus();

        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if(imm != null) {
            imm.showSoftInput(searchField_, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideFilter() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if(imm != null) {
            imm.hideSoftInputFromWindow(searchField_.getWindowToken(), 0);
        }

        searchBar_.setVisibility(View.GONE);
        searchField_.setText("");
        adapter_.setFilter("");
    }

    private void openSettingsDialog() {
        Intent intent = new Intent(this, SettingsActivity.class);
        startActivity(intent);
    }

    private void openInfoDialog() {
        WebView webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.loadUrl("file:///android_asset/info.html");

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(webView);
        builder.create();
        builder.show();
    }

    @Override
    public Loader<LoaderResult> onCreateLoader(int id, Bundle args) {
        IPath p = (IPath) args.getSerializable("path");

        gridView_.setEnabled(false);
        progress_.setVisibility(View.VISIBLE);

        if(p.equals(fs_.getRootPath())) {
            return new DeviceLoader(this, fs_);
        } else {
            return new PathLoader(this, fs_, p, false);
        }
    }

    @Override
    public void onLoadFinished(Loader<LoaderResult> loader, LoaderResult data) {
        gridView_.setAdapter(null); // Reset adapter to scroll to the top (scrollTo() does not work)
        adapter_.clear();
        gridView_.setAdapter(adapter_);

        gridView_.setEnabled(true);
        progress_.setVisibility(View.GONE);

        if(data.error == LoaderError.Success) {
            adapter_.addAll(data.paths, data.parent, fs_);
            currentPath_ = data.parent;

            if(currentPath_ != null && !currentPath_.getLastElementName().isEmpty()) {
                setTitle(currentPath_.getLastElementName());
            } else {
                setTitle(R.string.title_activity_sharedphotos_devices);
            }
        } else {
            Toast toast = Toast.makeText(getApplicationContext(), data.errorText, Toast.LENGTH_LONG);
            toast.show();

            currentPath_ = fs_.getRootPath();
            adapter_.clear();

            Bundle b = new Bundle();
            b.putSerializable("path", currentPath_);
            getLoaderManager().restartLoader(0, b, this);
        }

        if(state_.get(currentPath_.toString()) != null) {
            gridView_.onRestoreInstanceState(state_.get(currentPath_.toString()));
            state_.remove(currentPath_.toString());
        }

        // The filter is only meaningful inside a device listing. When we are back
        // at the device root, drop it and hide the input row.
        invalidateOptionsMenu();
        if(fs_ != null && currentPath_ != null && currentPath_.equals(fs_.getRootPath())) {
            hideFilter();
        }
    }

    @Override
    public void onLoaderReset(Loader<LoaderResult> loader) {
        setTitle(R.string.title_activity_sharedphotos_devices);

        adapter_.clear();
    }

    @Override
    public void onInitialized(IFilesystem filesystem) {
        fs_ = filesystem;

        IPath target = currentPath_ != null ? currentPath_ : fs_.getRootPath();
        Bundle b = new Bundle();
        b.putSerializable("path", target);
        getLoaderManager().initLoader(0, b, this);
    }

    @Override
    public void onDestroyed(IFilesystem filesystem) {
        fs_ = null;
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        state_.put(currentPath_.toString(), gridView_.onSaveInstanceState());
        IPath path = adapter_.getItem(position);
        IPath target = currentPath_.concat(path);

        if(target.isFile()) {
            Intent intent = new Intent(this, SlideshowActivity.class);
            intent.putExtra("path", target);
            startActivity(intent);
        } else {
            fsFactory_.makeDirty(target);
            state_.remove(target.toString());
            
            Bundle b = new Bundle();
            b.putSerializable("path", target);
            getLoaderManager().restartLoader(0, b, this);
        }
    }

    private void navigateUp() {
        if(currentPath_ == null ||
           (fs_ != null && currentPath_.equals(fs_.getRootPath()))) {
            finish();
            return;
        }

        IPath target = currentPath_.getParent();

        Bundle b = new Bundle();
        b.putSerializable("path", target);
        getLoaderManager().restartLoader(0, b, this);
    }

    private void setTitle(String title) {
        if (isTV) {
            TextView t = (TextView) findViewById(R.id.title);
            t.setText(title);
        } else {
            getSupportActionBar().setTitle(title);
        }
    }
}
