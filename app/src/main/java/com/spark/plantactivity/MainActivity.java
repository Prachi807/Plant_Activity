package com.spark.plantactivity;

import androidx.appcompat.app.AppCompatActivity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

import okhttp3.*;
import org.json.JSONObject;

public class MainActivity extends AppCompatActivity {

    private static final int PICK_IMAGE = 1;
    private static final String TAG = "PlantApp";

    ImageView plantImage;
    TextView txtResult;
    Button btnSelect, btnUpload, btnHistory;
    Uri imageUri;

    FirebaseStorage storage;
    StorageReference storageReference;
    DatabaseReference databaseReference;

    ProgressDialog progressDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        plantImage = findViewById(R.id.plantImage);
        txtResult = findViewById(R.id.txtResult);
        btnSelect = findViewById(R.id.btnSelect);
        btnUpload = findViewById(R.id.btnUpload);
        btnHistory = findViewById(R.id.btnHistory);

        storage = FirebaseStorage.getInstance();
        storageReference = storage.getReference();
        databaseReference = FirebaseDatabase.getInstance().getReference("PlantHistory");

        progressDialog = new ProgressDialog(this);
        progressDialog.setMessage("Uploading...");

        btnSelect.setOnClickListener(v -> selectImage());

        btnUpload.setOnClickListener(v -> {
            if (imageUri != null) {
                uploadImage();
            } else {
                Toast.makeText(MainActivity.this, "Select an image first", Toast.LENGTH_SHORT).show();
            }
        });

        btnHistory.setOnClickListener(v -> {
            startActivity(new Intent(MainActivity.this, MainActivity.class));
        });
    }

    private void selectImage() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        startActivityForResult(intent, PICK_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == PICK_IMAGE && resultCode == RESULT_OK && data != null) {
            imageUri = data.getData();
            try {
                Bitmap bitmap = MediaStore.Images.Media.getBitmap(getContentResolver(), imageUri);
                plantImage.setImageBitmap(bitmap);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    // ✅ Fixed uploadImage method with debug logs
    private void uploadImage() {
        if (imageUri == null) {
            Toast.makeText(this, "No image selected!", Toast.LENGTH_SHORT).show();
            return;
        }

        progressDialog.show();
        String fileName = "plant_" + System.currentTimeMillis() + ".jpg";
        StorageReference ref = storageReference.child("plants/" + fileName);

        Log.d(TAG, "Uploading to Firebase: " + fileName);

        ref.putFile(imageUri)
                .addOnSuccessListener(taskSnapshot -> {
                    Log.d(TAG, "Upload success. Fetching URL...");
                    ref.getDownloadUrl().addOnSuccessListener(uri -> {
                        progressDialog.dismiss();
                        String imageUrl = uri.toString();
                        Log.d(TAG, "Download URL: " + imageUrl);

                        // Call Plant.id API
                        detectPlantWithPlantId(imageUrl);

                    }).addOnFailureListener(e -> {
                        progressDialog.dismiss();
                        Log.e(TAG, "Failed to get URL: " + e.getMessage());
                        Toast.makeText(MainActivity.this, "Failed to get URL", Toast.LENGTH_SHORT).show();
                    });
                })
                .addOnFailureListener(e -> {
                    progressDialog.dismiss();
                    Log.e(TAG, "Upload failed: " + e.getMessage());
                    Toast.makeText(MainActivity.this, "Upload failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
    }

    // ✅ Plant.id detection
    private void detectPlantWithPlantId(String imageUrl) {
        OkHttpClient client = new OkHttpClient();

        JSONObject json = new JSONObject();
        try {
            json.put("api_key", "YOUR_PLANT_ID_API_KEY"); // 🔑 Replace with your real key
            json.put("images", new String[]{imageUrl});
            json.put("modifiers", new String[]{"crops_fast", "similar_images"});
            json.put("plant_details", new String[]{"common_names", "wiki_description"});
        } catch (Exception e) {
            e.printStackTrace();
        }

        RequestBody body = RequestBody.create(
                json.toString(),
                MediaType.parse("application/json")
        );

        Request request = new Request.Builder()
                .url("https://api.plant.id/v2/identify")
                .post(body)
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e(TAG, "Plant.id API failed: " + e.getMessage());
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this, "Detection failed", Toast.LENGTH_SHORT).show()
                );
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (response.isSuccessful()) {
                    String result = response.body().string();
                    Log.d(TAG, "Plant.id Response: " + result);

                    try {
                        JSONObject res = new JSONObject(result);
                        String plantName = res.getJSONArray("suggestions")
                                .getJSONObject(0)
                                .getJSONObject("plant_details")
                                .getJSONArray("common_names")
                                .getString(0);

                        String description = res.getJSONArray("suggestions")
                                .getJSONObject(0)
                                .getJSONObject("plant_details")
                                .getJSONObject("wiki_description")
                                .getString("value");

                        runOnUiThread(() -> {
                            txtResult.setText("Detected: " + plantName + "\n\n" + description);

                            // Save to Firebase Realtime DB
                            String timeStamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());
                            HashMap<String, Object> map = new HashMap<>();
                            map.put("plantName", plantName);
                            map.put("description", description);
                            map.put("imageUrl", imageUrl);
                            map.put("scannedAt", timeStamp);

                            databaseReference.push().setValue(map);
                            Toast.makeText(MainActivity.this, "Uploaded & Saved", Toast.LENGTH_SHORT).show();
                        });

                    } catch (Exception e) {
                        e.printStackTrace();
                        runOnUiThread(() -> txtResult.setText("Could not parse detection result"));
                    }
                } else {
                    Log.e(TAG, "Plant.id API error: " + response.code());
                }
            }
        });
    }
}
