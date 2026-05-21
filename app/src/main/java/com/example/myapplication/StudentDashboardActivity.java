package com.example.myapplication;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;
import android.util.Log;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

public class StudentDashboardActivity extends AppCompatActivity {

    private MapView map;
    private EditText etBusSearch;
    private Button btnSearch, btnLogout;
    private FloatingActionButton fabRecenter;
    private TextView tvStatus;
    private DatabaseReference mDatabase;
    private Marker busMarker;
    private MyLocationNewOverlay myLocationOverlay;
    private ValueEventListener locationListener;
    private String currentTrackedBus;
    private GeoPoint currentBusPos;
    private boolean isFirstFix = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Enable offline persistence
        FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).setPersistenceEnabled(true);
        Log.d("BusTracker", "Connecting to Firebase: " + FirebaseConfig.DATABASE_URL);
        // Load osmdroid configuration correctly
        Context ctx = getApplicationContext();
        Configuration.getInstance().load(ctx, PreferenceManager.getDefaultSharedPreferences(ctx));
        // Set User-Agent AFTER loading to ensure it persists and is compliant with OSM policy
        String uniqueUserAgent = "BusTrackerApp/1.0 (" + getPackageName() + ")";
        Configuration.getInstance().setUserAgentValue(uniqueUserAgent);

        setContentView(R.layout.activity_student_dashboard);


        // Explicitly use the regional database URL
        mDatabase = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference();

        etBusSearch = findViewById(R.id.etBusSearch);
        btnSearch = findViewById(R.id.btnSearch);
        btnLogout = findViewById(R.id.btnLogout);
        fabRecenter = findViewById(R.id.fabRecenter);
        tvStatus = findViewById(R.id.tvStatus);
        map = findViewById(R.id.map);

        requestPermissions();

        if (map != null) {
            map.setTileSource(TileSourceFactory.MAPNIK);
            map.setMultiTouchControls(true);

            // Limit zoom to valid tile ranges to prevent 404s
            map.setMaxZoomLevel(20.0);
            map.setMinZoomLevel(3.0);



            myLocationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), map);
            myLocationOverlay.enableMyLocation();
            map.getOverlays().add(myLocationOverlay);
        }

        // Connection monitor
        Log.d("BusTracker", "Connecting to Firebase: " + FirebaseConfig.DATABASE_URL);
        // Keep connection alive
        DatabaseReference connectedRef = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL)
                .getReference(".info/connected");

        connectedRef.addValueEventListener(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Boolean connected = snapshot.getValue(Boolean.class);
                boolean isConnected = connected != null && connected;

                Log.d("BusTracker", "Firebase Connection State: " + isConnected);

                if (isConnected) {
                    tvStatus.setText("Status: Online");
                    tvStatus.setTextColor(ContextCompat.getColor(StudentDashboardActivity.this, android.R.color.holo_green_dark));
                } else {
                    tvStatus.setText("Status: Offline - Check Internet");
                    tvStatus.setTextColor(ContextCompat.getColor(StudentDashboardActivity.this, android.R.color.holo_red_dark));
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Log.e("BusTracker", "Connection monitor cancelled: " + error.getMessage());
            }
        });

// Force keep synced (helps maintain connection)
        FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL)
                .getReference("locations").keepSynced(true);

        fabRecenter.setOnClickListener(v -> {
            if (currentBusPos != null) {
                map.getController().setZoom(19.0);
                map.getController().animateTo(currentBusPos);
            } else {
                Toast.makeText(this, "No bus being tracked", Toast.LENGTH_SHORT).show();
            }
        });

        btnSearch.setOnClickListener(v -> {
            String busNumber = etBusSearch.getText().toString().trim();
            if (!TextUtils.isEmpty(busNumber)) {
                trackBus(busNumber);
            } else {
                Toast.makeText(this, "Please enter a bus number", Toast.LENGTH_SHORT).show();
            }
        });

        btnLogout.setOnClickListener(v -> {
            FirebaseAuth.getInstance().signOut();
            startActivity(new Intent(StudentDashboardActivity.this, LoginActivity.class));
            finish();
        });
    }

    private void requestPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
    }

    private void trackBus(String busNumber) {
        // Remove old listener if exists
        if (locationListener != null && currentTrackedBus != null) {
            mDatabase.child("locations").child(currentTrackedBus).removeEventListener(locationListener);
        }
        if (busMarker != null) {
            map.getOverlays().remove(busMarker);
            busMarker = null;
        }

        currentTrackedBus = busNumber.toUpperCase().trim().replaceAll("\\s+", "");
        isFirstFix = true;

        tvStatus.setText("Status: Connecting to " + currentTrackedBus + "...");
        tvStatus.setTextColor(ContextCompat.getColor(this, android.R.color.holo_blue_dark));

        Log.d("BusTracker", "🔴 Starting to track bus: " + currentTrackedBus);

        // Important: Use the same Firebase instance as Driver
        DatabaseReference busRef = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL)
                .getReference("locations").child(currentTrackedBus);

        locationListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Log.d("BusTracker", "📥 Data received for " + currentTrackedBus + " | Exists: " + snapshot.exists());

                if (snapshot.exists()) {
                    try {
                        Double lat = snapshot.child("latitude").getValue(Double.class);
                        Double lng = snapshot.child("longitude").getValue(Double.class);

                        Log.d("BusTracker", "📍 Raw data -> Lat: " + lat + ", Lng: " + lng);

                        if (lat != null && lng != null) {
                            currentBusPos = new GeoPoint(lat, lng);
                            float bearing = 0f;

                            Object bearingObj = snapshot.child("bearing").getValue();
                            if (bearingObj != null) bearing = Float.parseFloat(bearingObj.toString());

                            tvStatus.setText("Status: Tracking " + currentTrackedBus + " (Live)");
                            updateMarker(currentBusPos, currentTrackedBus, bearing);
                        }
                    } catch (Exception e) {
                        Log.e("BusTracker", "Error parsing location: " + e.getMessage());
                    }
                } else {
                    tvStatus.setText("Status: Bus " + currentTrackedBus + " not found");
                    Log.d("BusTracker", "❌ Bus node does not exist in Firebase");
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Log.e("BusTracker", "❌ Firebase Error: " + error.getMessage());
                tvStatus.setText("Error: " + error.getMessage());
            }
        };

        busRef.addValueEventListener(locationListener);
        Log.d("BusTracker", "✅ Listener successfully attached to: " + currentTrackedBus);
    }

    private void updateMarker(GeoPoint position, String title, float bearing) {
        if (map == null || position == null) {
            Log.e("BusTracker", "updateMarker failed: map or position is null");
            return;
        }

        runOnUiThread(() -> {
            try {
                // Create marker if not exists
                if (busMarker == null) {
                    busMarker = new Marker(map);
                    busMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
                    busMarker.setFlat(true);

                    // Load icon safely
                    Drawable drawable = ResourcesCompat.getDrawable(getResources(), R.drawable.college_bus, null);
                    if (drawable != null) {
                        Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                        Bitmap scaledBitmap = Bitmap.createScaledBitmap(bitmap, 130, 130, true);
                        busMarker.setIcon(new BitmapDrawable(getResources(), scaledBitmap));
                        Log.d("BusTracker", "Bus icon loaded successfully");
                    } else {
                        Log.e("BusTracker", "college_bus drawable NOT FOUND!");
                    }

                    map.getOverlays().add(busMarker);
                    Log.d("BusTracker", "New marker added to map");
                }

                // Update position and rotation
                busMarker.setPosition(position);
                busMarker.setRotation(bearing);
                busMarker.setTitle("Bus: " + title + " (Live)");

                // Force map refresh
                map.invalidate();
                map.postInvalidate();

                if (isFirstFix) {
                    map.getController().setZoom(18.5);
                    map.getController().animateTo(position);
                    isFirstFix = false;
                    Toast.makeText(this, "✅ Bus Located Successfully!", Toast.LENGTH_LONG).show();
                }

                Log.d("BusTracker", "✅ Marker updated at: " + position.getLatitude() + ", " + position.getLongitude());

            } catch (Exception e) {
                Log.e("BusTracker", "Error in updateMarker: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (map != null) map.onResume();
    }

    @Override
    public void onPause() {
        super.onPause();
        if (map != null) map.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (locationListener != null && currentTrackedBus != null) {
            mDatabase.child("locations").child(currentTrackedBus).removeEventListener(locationListener);
        }
    }
}