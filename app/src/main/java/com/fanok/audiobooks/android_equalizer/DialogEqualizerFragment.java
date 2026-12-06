package com.fanok.audiobooks.android_equalizer;


import static com.fanok.audiobooks.android_equalizer.EqualizerFragment.Broadcast_EqualizerEnabled;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.media.audiofx.Equalizer;
import android.media.audiofx.PresetReverb;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.DialogFragment;
import androidx.preference.PreferenceManager;
import com.db.chart.model.LineSet;
import com.db.chart.view.AxisController;
import com.db.chart.view.ChartView;
import com.db.chart.view.LineChartView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.service.BalanceAudioProcessor;
import com.fanok.audiobooks.service.SkipSilenceProcessor;
import java.util.ArrayList;
import java.util.Locale;
import org.jetbrains.annotations.NotNull;


/**
 * The equalizer dialog. Bands come from the device ({@link Equalizer#getNumberOfBands()}), one column each; when
 * the audio effects cannot be created the dialog says so and closes instead of crashing (UI-06).
 */
public class DialogEqualizerFragment extends DialogFragment {
    public static final String ARG_AUDIO_SESSIOIN_ID = "audio_session_id";
    private static final String TAG = DialogEqualizerFragment.class.getSimpleName();
    /** A balance this close to the centre, dragged to, is the centre. */
    private static final int BALANCE_DETENT = 4;
    private static int textColor = Color.WHITE;
    private static int themeColor = Color.parseColor("#B24242");
    private static int backgroundColor = Color.WHITE;
    private static int themeRes = 0;

    private static String titleString = "";

    private static int titleRes = 0;

    private Equalizer mEqualizer;



    private LineSet dataset;

    private LineChartView chart;

    private float[] points;

    private int y = 0;

    private SeekBar[] seekBarFinal = new SeekBar[0];

    private Spinner presetSpinner;

    private Context ctx;

    private int audioSesionId;

    private TextView titleTextView;

    private AnalogController bassController;

    private AnalogController reverbController;

    private int[] levels = new int[0];

    /** The chosen preset is moving the bands: their changes are the preset's, not the user's. */
    private boolean applyingPreset;

    public DialogEqualizerFragment() {
        // Required empty public constructor
    }

    public static DialogEqualizerFragment newInstance(int audioSessionId) {
        Bundle args = new Bundle();
        args.putInt(ARG_AUDIO_SESSIOIN_ID, audioSessionId);
        DialogEqualizerFragment fragment = new DialogEqualizerFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public static Builder newBuilder() {
        return new Builder();
    }

    @Override
    public int getTheme() {
        if (themeRes != 0) {
            return themeRes;
        } else {
            return super.getTheme();
        }
    }

    @Override
    public void onAttach(@NotNull Context context) {
        super.onAttach(context);
        ctx = context;
    }

    /** The room is the player's (an auxiliary send, see {@code MediaPlayerService.applyReverb}), not the dialog's. */
    private void sendReverbChanged() {
        requireContext().sendBroadcast(new Intent(EqualizerFragment.Broadcast_ReverbChanged)
                .setPackage(requireContext().getPackageName()));
    }

    private void sendEqualizerEnabled(boolean enabled) {
        Intent intent = new Intent(Broadcast_EqualizerEnabled);
        intent.putExtra("enabled", enabled);
        intent.setPackage(requireContext().getPackageName());
        requireContext().sendBroadcast(intent.setPackage(requireContext().getPackageName()));
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        new StorageUtil(requireContext()).loadEqualizerSettings();
        sendEqualizerEnabled(false);

        Settings.isEditing = true;

        if (getArguments() != null && getArguments().containsKey(ARG_AUDIO_SESSIOIN_ID)) {
            audioSesionId = getArguments().getInt(ARG_AUDIO_SESSIOIN_ID);
        }

        if (Settings.equalizerModel == null) {
            Settings.equalizerModel = new EqualizerModel();
            Settings.equalizerModel.setReverbPreset(PresetReverb.PRESET_NONE);
            Settings.equalizerModel.setBassStrength((short) 0);
        }

        try {
            mEqualizer = new Equalizer(0, audioSesionId);
        } catch (RuntimeException e) {
            Log.w(TAG, "No equalizer for session " + audioSesionId, e);
            return; // onViewCreated closes the dialog with a message
        }

        mEqualizer.setEnabled(Settings.isEqualizerEnabled);
        short bands = mEqualizer.getNumberOfBands();
        levels = Settings.bandLevels(bands);
        try {
            Settings.applyTo(mEqualizer);
        } catch (IllegalArgumentException e) {
            Settings.presetPos = 0;
            Settings.applyTo(mEqualizer);
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
            Bundle savedInstanceState) {
        return inflater.inflate(R.layout.dialog_fragment_equalizer, container, false);
    }

    @Override
    public void onStart() {
        super.onStart();
        // a dialog keeps its portrait width on its side: in landscape its two columns take most of the screen
        Window window = getDialog() == null ? null : getDialog().getWindow();
        if (window != null && getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            window.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.85),
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (mEqualizer == null) {
            Toast.makeText(ctx, R.string.equalizer_unavailable, Toast.LENGTH_SHORT).show();
            dismissAllowingStateLoss();
            return;
        }

        ImageView backBtn = view.findViewById(R.id.equalizer_back_btn);
        backBtn.setOnClickListener(v -> dismiss());
        backBtn.setColorFilter(textColor);
        view.findViewById(R.id.equalizerLayout).setBackgroundColor(backgroundColor);

        titleTextView = view.findViewById(R.id.equalizer_fragment_title);
        titleTextView.setTextColor(textColor);
        if (titleRes != 0) {
            try {
                titleTextView.setText(getString(titleRes));
            } catch (Exception e) {
                Log.e(TAG, "onViewCreated: unable to set title because " + e.getLocalizedMessage());
            }
        } else if (!TextUtils.isEmpty(titleString)) {
            titleTextView.setText(titleString);
        }
        SwitchCompat equalizerSwitch = view.findViewById(R.id.equalizer_switch);
        equalizerSwitch.setChecked(Settings.isEqualizerEnabled);
        equalizerSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            mEqualizer.setEnabled(isChecked);
            Settings.isEqualizerEnabled = isChecked;
            Settings.applyBass(Settings.equalizerModel.getBassStrength());
            sendReverbChanged();
        });

        presetSpinner = view.findViewById(R.id.equalizer_preset_spinner);
        presetSpinner.getBackground().setColorFilter(textColor, PorterDuff.Mode.SRC_ATOP);
        bindBalance(view);
        bindBoost(view);
        // night sound, like the balance, is the sink's: heard at once, with the equalizer switch off too
        SwitchCompat nightSwitch = view.findViewById(R.id.equalizer_night);
        nightSwitch.setTextColor(textColor);
        nightSwitch.setChecked(Settings.nightSound);
        nightSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                BalanceAudioProcessor.setNightSound(Settings.nightSound = isChecked));
        // the setting of Настройки → Воспроизведение: the player follows the preference at once
        SwitchCompat skipSilence = view.findViewById(R.id.equalizer_skip_silence);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        skipSilence.setTextColor(textColor);
        skipSilence.setChecked(prefs.getBoolean(SkipSilenceProcessor.PREF, false));
        skipSilence.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SkipSilenceProcessor.PREF, isChecked).apply());

        chart = view.findViewById(R.id.lineChart);
        Paint paint = new Paint();
        dataset = new LineSet();

        bassController = view.findViewById(R.id.controllerBass);
        reverbController = view.findViewById(R.id.controller3D);

        bassController.setMax(Settings.BASS_STEPS);
        reverbController.setMax(PresetReverb.PRESET_PLATE); // one step per room, 0 being none
        bassController.setLabel(getString(R.string.equalizer_bass));
        reverbController.setLabel(getString(R.string.equalizer_3d));


        bassController.circlePaint2.setColor(themeColor);
        bassController.linePaint.setColor(themeColor);
        bassController.invalidate();
        reverbController.circlePaint2.setColor(themeColor);
        reverbController.linePaint.setColor(themeColor);
        reverbController.invalidate();

        int x = 0;
        if (!Settings.isEqualizerReloaded) {
            x = Settings.bassStep(Settings.equalizerModel.getBassStrength());

            y = Settings.equalizerModel.getReverbPreset();
        } else {
            x = Settings.bassStep(Settings.bassStrength);
            y = Settings.reverbPreset;
        }
        bassController.setProgress(x);
        reverbController.setProgress(y);

        bassController.setOnProgressChangedListener(
                progress -> {
                    Settings.bassStrength = Settings.bassStrength(progress);
                    try {
                        Settings.applyBass(Settings.bassStrength);
                        Settings.equalizerModel.setBassStrength(Settings.bassStrength);
                    } catch (Exception e) {
                        Log.e(TAG, "onViewCreated: " + e.getLocalizedMessage());
                    }
                });

        reverbController.setOnProgressChangedListener(
                progress -> {
                    Settings.reverbPreset = (short) progress;
                    try {
                        Settings.equalizerModel.setReverbPreset(Settings.reverbPreset);
                        sendReverbChanged();
                    } catch (Exception e) {
                        Log.e(TAG, "onViewCreated: " + e.getLocalizedMessage());
                    }
                    y = progress;
                });

        final short numberOfFrequencyBands = mEqualizer.getNumberOfBands();
        points = new float[numberOfFrequencyBands];
        seekBarFinal = new SeekBar[numberOfFrequencyBands];

        final short lowerEqualizerBandLevel = mEqualizer.getBandLevelRange()[0];
        final short upperEqualizerBandLevel = mEqualizer.getBandLevelRange()[1];

        LinearLayout bandsContainer = view.findViewById(R.id.equalizerContainer);
        bandsContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(ctx);

        for (short i = 0; i < numberOfFrequencyBands; i++) {
            final short equalizerBandIndex = i;
            final int bandPosition = i;
            View column = inflater.inflate(R.layout.equalizer_band, bandsContainer, false);
            bandsContainer.addView(column);
            SeekBar seekBar = column.findViewById(R.id.bandSeekBar);
            TextView textView = column.findViewById(R.id.bandLabel);
            String label = frequencyLabel(mEqualizer.getCenterFreq(equalizerBandIndex));

            seekBarFinal[i] = seekBar;
            seekBar.getProgressDrawable().setColorFilter(
                    new PorterDuffColorFilter(Color.DKGRAY, PorterDuff.Mode.SRC_IN));
            seekBar.getThumb().setColorFilter(
                    new PorterDuffColorFilter(themeColor, PorterDuff.Mode.SRC_IN));
            seekBar.setMax(upperEqualizerBandLevel - lowerEqualizerBandLevel);
            //all bands share one id: a restored view state would give every band the last one's level; the levels
            //are set from Settings below
            seekBar.setSaveEnabled(false);
            seekBar.setContentDescription(getString(R.string.equalizer_band_description, label));

            textView.setText(label);
            textView.setTextColor(textColor);
            textView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);

            if (Settings.isEqualizerReloaded) {
                points[i] = levels[i] - lowerEqualizerBandLevel;
                seekBar.setProgress(levels[i] - lowerEqualizerBandLevel);
            } else {
                points[i] = mEqualizer.getBandLevel(equalizerBandIndex) - lowerEqualizerBandLevel;
                seekBar.setProgress(mEqualizer.getBandLevel(equalizerBandIndex) - lowerEqualizerBandLevel);
                levels[i] = mEqualizer.getBandLevel(equalizerBandIndex);
            }
            dataset.addPoint(label, points[i]);
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!applyingPreset && Settings.presetPos != 0) {
                        //moved by a key (D-pad, keyboard) or an accessibility action, which report fromUser=false
                        //and never start tracking: the preset becomes custom as with a touch
                        presetSpinner.setSelection(0);
                        Settings.presetPos = 0;
                        Settings.equalizerModel.setPresetPos(0);
                    }
                    mEqualizer.setBandLevel(equalizerBandIndex,
                            (short) (progress + lowerEqualizerBandLevel));
                    points[bandPosition] = mEqualizer.getBandLevel(equalizerBandIndex)
                            - lowerEqualizerBandLevel;
                    levels[bandPosition] = progress + lowerEqualizerBandLevel;
                    dataset.updateValues(points);
                    chart.notifyDataUpdate();
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    presetSpinner.setSelection(0);
                    Settings.presetPos = 0;
                    Settings.equalizerModel.setPresetPos(0);
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {

                }
            });

        }
        Settings.isEqualizerReloaded = true;

        equalizeSound();

        paint.setColor(textColor);
        paint.setStrokeWidth((float) (1.10 * Settings.ratio));

        dataset.setColor(themeColor);
        dataset.setSmooth(true);
        dataset.setThickness(5);

        chart.setXAxis(false);
        chart.setYAxis(false);

        chart.setYLabels(AxisController.LabelPosition.NONE);
        chart.setXLabels(AxisController.LabelPosition.NONE);
        chart.setGrid(ChartView.GridType.NONE, 7, 10, paint);

        chart.setAxisBorderValues(Math.min(-300, lowerEqualizerBandLevel - 300),
                Math.max(3300, upperEqualizerBandLevel - lowerEqualizerBandLevel + 300));

        chart.addData(dataset);
        chart.show();
        bindRemote(view);
    }

    /**
     * The left/right balance bar: heard at once, saved with the other settings when the dialog closes. It is not an
     * effect of the session, so it plays whether the equalizer switch is on or off.
     */
    private void bindBalance(@NonNull View view) {
        ((TextView) view.findViewById(R.id.equalizer_balance_left)).setTextColor(textColor);
        ((TextView) view.findViewById(R.id.equalizer_balance_right)).setTextColor(textColor);
        view.findViewById(R.id.equalizer_balance_centre).setBackgroundColor(textColor);
        SeekBar balanceBar = view.findViewById(R.id.equalizer_balance);
        balanceBar.getProgressDrawable().setColorFilter(
                new PorterDuffColorFilter(Color.DKGRAY, PorterDuff.Mode.SRC_IN));
        if (balanceBar.getProgressDrawable() instanceof LayerDrawable) {
            // a balance is no amount: one even track, without a fill from the left edge
            LayerDrawable track = (LayerDrawable) balanceBar.getProgressDrawable();
            Drawable fill = track.findDrawableByLayerId(android.R.id.progress);
            Drawable rail = track.findDrawableByLayerId(android.R.id.background);
            if (fill != null) fill.setAlpha(0);
            if (rail != null) rail.setAlpha(255);
        }
        balanceBar.getThumb().setColorFilter(new PorterDuffColorFilter(themeColor, PorterDuff.Mode.SRC_IN));
        balanceBar.setMax(2 * BalanceAudioProcessor.MAX);
        balanceBar.setProgress(Settings.balance + BalanceAudioProcessor.MAX);
        balanceBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int balance = progress - BalanceAudioProcessor.MAX;
                if (fromUser && balance != 0 && Math.abs(balance) <= BALANCE_DETENT) {
                    seekBar.setProgress(BalanceAudioProcessor.MAX); //the centre holds the thumb
                    return;
                }
                Settings.balance = balance;
                BalanceAudioProcessor.setBalance(balance);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {

            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {

            }
        });
    }

    /** The volume boost, 100 % to 200 %: heard at once, saved with the other settings, like the balance. */
    private void bindBoost(@NonNull View view) {
        SeekBar bar = view.findViewById(R.id.equalizer_boost);
        TextView label = view.findViewById(R.id.equalizer_boost_label);
        TextView value = view.findViewById(R.id.equalizer_boost_value);
        if (bar == null || label == null || value == null) {
            return; // a layout without the row (the fork's landscape crash) leaves the boost as it is
        }
        label.setTextColor(textColor);
        value.setTextColor(textColor);
        bar.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(Color.DKGRAY, PorterDuff.Mode.SRC_IN));
        bar.getThumb().setColorFilter(new PorterDuffColorFilter(themeColor, PorterDuff.Mode.SRC_IN));
        bar.setMax(BalanceAudioProcessor.BOOST_MAX);
        bar.setKeyProgressIncrement(10); // a remote steps by 10 %
        bar.setProgress(Settings.boost);
        value.setText(getString(R.string.equalizer_boost_value, 100 + Settings.boost));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                Settings.boost = progress;
                BalanceAudioProcessor.setBoost(progress);
                value.setText(getString(R.string.equalizer_boost_value, 100 + progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {

            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {

            }
        });
    }

    /**
     * A TV remote: the bands keep Up and Down (they change the level), so Right from the last band goes on to the
     * knobs and Left from the first one back to the preset list above them; the top row is walked by links, and the
     * remote starts on the balance, the first thing it can change. Off a TV nothing changes.
     */
    private void bindRemote(@NonNull View view) {
        if (getDialog() == null || !ListFocus.isTv(requireContext())) {
            return;
        }
        View back = view.findViewById(R.id.equalizer_back_btn);
        back.setNextFocusRightId(R.id.equalizer_switch);
        back.setNextFocusDownId(R.id.equalizer_balance);
        view.findViewById(R.id.equalizer_switch).setNextFocusLeftId(R.id.equalizer_back_btn);
        View balance = view.findViewById(R.id.equalizer_balance);
        balance.setNextFocusUpId(R.id.equalizer_back_btn);
        view.post(balance::requestFocus);
        ViewGroup bands = view.findViewById(R.id.equalizerContainer);
        getDialog().setOnKeyListener((dialog, keyCode, event) -> {
            View focused = getDialog() == null ? null : getDialog().getCurrentFocus();
            if (event.getAction() != KeyEvent.ACTION_DOWN || focused == null) {
                return false;
            }
            View column = focused;
            while (column != null && column.getParent() != bands) {
                column = column.getParent() instanceof View ? (View) column.getParent() : null;
            }
            if (column == null) {
                return false;
            }
            int index = bands.indexOfChild(column);
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && index == bands.getChildCount() - 1) {
                return bassController.requestFocus();
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) {
                return presetSpinner.requestFocus();
            }
            return false;
        });
    }

    /** "60 Hz", "3.6 kHz": the band's centre frequency given in millihertz. */
    static String frequencyLabel(int centerFreqMilliHz) {
        int hz = centerFreqMilliHz / 1000;
        if (hz < 1000) {
            return hz + " Hz";
        }
        if (hz % 1000 == 0) {
            return (hz / 1000) + " kHz";
        }
        return String.format(Locale.ROOT, "%.1f kHz", hz / 1000f);
    }


    public TextView getTitleTextView() {
        return titleTextView;
    }

    public AnalogController getBassController() {
        return bassController;
    }

    public AnalogController getReverbController() {
        return reverbController;
    }


    public void equalizeSound() {
        ArrayList<String> equalizerPresetNames = new ArrayList<>();
        ArrayAdapter<String> equalizerPresetSpinnerAdapter = new ArrayAdapter<>(ctx,
                R.layout.spinner_item,
                equalizerPresetNames);
        equalizerPresetSpinnerAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item);
        equalizerPresetNames.add(getString(R.string.equalizer_custom));

        for (short i = 0; i < mEqualizer.getNumberOfPresets(); i++) {
            equalizerPresetNames.add(mEqualizer.getPresetName(i));
        }

        presetSpinner.setAdapter(equalizerPresetSpinnerAdapter);
        if (Settings.isEqualizerReloaded && Settings.presetPos != 0
                && Settings.presetPos < equalizerPresetNames.size()) {
            presetSpinner.setSelection(Settings.presetPos);
        }

        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                try {
                    if (position != 0) {
                        mEqualizer.usePreset((short) (position - 1));
                        Settings.presetPos = position;

                        final short lowerEqualizerBandLevel = mEqualizer.getBandLevelRange()[0];

                        applyingPreset = true;
                        try {
                            for (short i = 0; i < seekBarFinal.length; i++) {
                                seekBarFinal[i].setProgress(
                                        mEqualizer.getBandLevel(i) - lowerEqualizerBandLevel);
                                points[i] = mEqualizer.getBandLevel(i) - lowerEqualizerBandLevel;
                                levels[i] = mEqualizer.getBandLevel(i);
                            }
                        } finally {
                            applyingPreset = false;
                        }
                        dataset.updateValues(points);
                        chart.notifyDataUpdate();
                    }
                } catch (Exception e) {
                    Toast.makeText(ctx, R.string.equalizer_error, Toast.LENGTH_SHORT).show();
                }
                Settings.equalizerModel.setPresetPos(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {

            }
        });
    }

    @Override
    public void onDestroy() {

        if (mEqualizer != null) {
            new StorageUtil(requireContext()).saveEqualizerSettings();
        }
        sendEqualizerEnabled(true);

        if (mEqualizer != null) {
            mEqualizer.release();
        }

        Settings.isEditing = false;

        super.onDestroy();

    }

    public static class Builder {
        private int id = -1;

        public Builder setThemeRes(int res) {
            themeRes = res;
            return this;
        }

        public Builder setAudioSessionId(int id) {
            this.id = id;
            return this;
        }

        public Builder setAccentColor(int color) {
            themeColor = color;
            return this;
        }

        public Builder themeColor(int color) {
            backgroundColor = color;
            return this;
        }

        public Builder textColor(int color) {
            textColor = color;
            return this;
        }

        public Builder title(@StringRes int title) {
            titleRes = title;
            return this;
        }

        public Builder title(@NonNull String title) {
            titleString = title;
            return this;
        }

        public DialogEqualizerFragment build() {
            return DialogEqualizerFragment.newInstance(id);
        }
    }


}
