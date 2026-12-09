package com.thecreativecafe.autoprint;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int PERMISSION_REQUEST = 44;
    private FirebaseAuth auth;
    private FirebaseFirestore db;
    private Spinner devices;
    private TextView status, printerStatus, orderCount, pendingCount;
    private EditText emailInput, passwordInput;
    private LinearLayout root, loginPanel, dashboard, orderList, menuList;
    private EditText menuCategoryInput, menuNameInput, menuPriceInput, menuDescriptionInput, menuImageInput;
    private String editingMenuId = null;
    private BluetoothAdapter bluetooth;
    private final ArrayList<BluetoothDevice> paired = new ArrayList<>();
    private ListenerRegistration ordersListener;
    private String filter = "ALL";
    private List<DocumentSnapshot> latestOrders = new ArrayList<>();
    private int gold = 0xFFE8BD59, white = 0xFFFFFFFF, muted = 0xFFB9B1A2;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        auth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();
        bluetooth = BluetoothAdapter.getDefaultAdapter();
        buildUi();
        requestNeededPermissions();
        if (auth.getCurrentUser() != null) showDashboard();
        else showLogin();
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setPadding(0, 7, 0, 7); return t;
    }
    private Button button(String value) {
        Button b = new Button(this); b.setText(value); return b;
    }
    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(18, 12, 18, 12); return l;
    }
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        root = vertical(); root.setBackgroundColor(0xFF101010);
        TextView brand = text("THE CREATIVE CAFE", 25, gold, true);
        brand.setGravity(Gravity.CENTER); brand.setPadding(0,18,0,4); root.addView(brand);
        TextView subtitle = text("OWNER APP  •  LIVE ORDERS & AUTO PRINT", 12, muted, true);
        subtitle.setGravity(Gravity.CENTER); root.addView(subtitle);
        loginPanel = vertical(); dashboard = vertical();
        root.addView(loginPanel); root.addView(dashboard);
        scroll.addView(root); setContentView(scroll);
    }

    private void showLogin() {
        if (ordersListener != null) { ordersListener.remove(); ordersListener = null; }
        loginPanel.removeAllViews(); dashboard.setVisibility(View.GONE); loginPanel.setVisibility(View.VISIBLE);
        loginPanel.addView(text("Admin Login", 21, gold, true));
        loginPanel.addView(text("તમારા Firebase Admin email અને passwordથી Login કરો.", 14, white, false));
        emailInput = new EditText(this); emailInput.setSingleLine(true); emailInput.setHint("Admin email");
        emailInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        loginPanel.addView(emailInput);
        passwordInput = new EditText(this); passwordInput.setSingleLine(true); passwordInput.setHint("Password");
        passwordInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        loginPanel.addView(passwordInput);
        Button login = button("LOGIN"); loginPanel.addView(login);
        status = text("", 14, gold, false); loginPanel.addView(status);
        login.setOnClickListener(v -> {
            String email=emailInput.getText().toString().trim(), pass=passwordInput.getText().toString();
            if(email.isEmpty() || pass.isEmpty()){status.setText("Email અને password દાખલ કરો.");return;}
            status.setText("Login થઈ રહ્યું છે...");
            auth.signInWithEmailAndPassword(email,pass).addOnSuccessListener(r -> showDashboard())
                .addOnFailureListener(e -> status.setText("Login નિષ્ફળ: "+e.getMessage()));
        });
    }

    private void showDashboard() {
        loginPanel.setVisibility(View.GONE); dashboard.setVisibility(View.VISIBLE); dashboard.removeAllViews();
        dashboard.addView(text("Owner Dashboard", 22, gold, true));
        TextView user=text("Login: "+auth.getCurrentUser().getEmail(),13,muted,false); dashboard.addView(user);
        Button logout=button("Logout"); dashboard.addView(logout);
        logout.setOnClickListener(v -> { auth.signOut(); showLogin(); });

        dashboard.addView(text("BLUETOOTH PRINTER",17,gold,true));
        printerStatus=text("Printer પસંદ કરો અને સેવ કરો.",14,white,false); dashboard.addView(printerStatus);
        devices=new Spinner(this); dashboard.addView(devices);
        Button refresh=button("Bluetooth Printer શોધો"); dashboard.addView(refresh); refresh.setOnClickListener(v -> loadDevices());
        Button save=button("પસંદ કરેલો Printer સેવ કરો"); dashboard.addView(save); save.setOnClickListener(v -> saveDevice());
        loadDevices();

        LinearLayout actions=new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        Button start=button("AUTO PRINT ચાલુ"); Button stop=button("બંધ કરો");
        actions.addView(start,new LinearLayout.LayoutParams(0,-2,1)); actions.addView(stop,new LinearLayout.LayoutParams(0,-2,1));
        dashboard.addView(actions);
        start.setOnClickListener(v -> startPrinting());
        stop.setOnClickListener(v -> { stopService(new Intent(this,OrderPrintService.class)); setStatus("Auto Print બંધ કરવાની વિનંતી મોકલી."); });
        status=text("Auto Print સ્થિતિ: તૈયાર",14,gold,false); dashboard.addView(status);

        dashboard.addView(text("ઓર્ડર સારાંશ",18,gold,true));
        orderCount=text("કુલ ઓર્ડર: —",15,white,false); dashboard.addView(orderCount);
        pendingCount=text("પ્રિન્ટ બાકી: —",15,white,false); dashboard.addView(pendingCount);

        LinearLayout filters=new LinearLayout(this); filters.setOrientation(LinearLayout.HORIZONTAL);
        Button all=button("બધા"); Button fresh=button("નવા"); Button printed=button("Printed");
        filters.addView(all,new LinearLayout.LayoutParams(0,-2,1));
        filters.addView(fresh,new LinearLayout.LayoutParams(0,-2,1));
        filters.addView(printed,new LinearLayout.LayoutParams(0,-2,1)); dashboard.addView(filters);
        all.setOnClickListener(v->{filter="ALL";renderOrders();});
        fresh.setOnClickListener(v->{filter="NEW";renderOrders();});
        printed.setOnClickListener(v->{filter="PRINTED";renderOrders();});
        dashboard.addView(text("MENU MANAGEMENT • વસ્તુ ઉમેરો / બદલો / કાઢો",18,gold,true));
        menuCategoryInput = new EditText(this); menuCategoryInput.setSingleLine(true); menuCategoryInput.setHint("Category (જેમ કે HOT COFFEE)"); dashboard.addView(menuCategoryInput);
        menuNameInput = new EditText(this); menuNameInput.setSingleLine(true); menuNameInput.setHint("વસ્તુનું નામ"); dashboard.addView(menuNameInput);
        menuPriceInput = new EditText(this); menuPriceInput.setSingleLine(true); menuPriceInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL); menuPriceInput.setHint("ભાવ ₹"); dashboard.addView(menuPriceInput);
        menuDescriptionInput = new EditText(this); menuDescriptionInput.setSingleLine(true); menuDescriptionInput.setHint("વર્ણન (વૈકલ્પિક)"); dashboard.addView(menuDescriptionInput);
        menuImageInput = new EditText(this); menuImageInput.setSingleLine(true); menuImageInput.setHint("ફોટો URL (વૈકલ્પિક)"); dashboard.addView(menuImageInput);
        LinearLayout menuActions = new LinearLayout(this); menuActions.setOrientation(LinearLayout.HORIZONTAL);
        Button saveMenu = button("વસ્તુ સેવ કરો"); Button clearMenu = button("નવું / સાફ કરો");
        menuActions.addView(saveMenu,new LinearLayout.LayoutParams(0,-2,1)); menuActions.addView(clearMenu,new LinearLayout.LayoutParams(0,-2,1)); dashboard.addView(menuActions);
        TextView menuStatus = text("મેનૂ લોડ થઈ રહ્યું છે…",13,muted,false); dashboard.addView(menuStatus);
        menuList = vertical(); menuList.setPadding(0,0,0,0); dashboard.addView(menuList);
        saveMenu.setOnClickListener(v -> saveMenuItem(menuStatus));
        clearMenu.setOnClickListener(v -> clearMenuForm(menuStatus));
        loadMenuItems(menuStatus);

        dashboard.addView(text("LIVE ORDERS / ORDER HISTORY",17,gold,true));
        orderList=vertical(); orderList.setPadding(0,0,0,0); dashboard.addView(orderList);
        listenOrders();
    }

    private void clearMenuForm(TextView menuStatus) {
        editingMenuId = null;
        menuCategoryInput.setText(""); menuNameInput.setText(""); menuPriceInput.setText("");
        menuDescriptionInput.setText(""); menuImageInput.setText("");
        menuStatus.setText("નવી વસ્તુ ઉમેરવા માટે વિગતો ભરો.");
    }

    private void saveMenuItem(TextView menuStatus) {
        String category=menuCategoryInput.getText().toString().trim();
        String name=menuNameInput.getText().toString().trim();
        String priceText=menuPriceInput.getText().toString().trim();
        if(category.isEmpty() || name.isEmpty() || priceText.isEmpty()) {
            menuStatus.setText("Category, વસ્તુનું નામ અને ભાવ ફરજિયાત છે."); return;
        }
        double price;
        try { price=Double.parseDouble(priceText); if(price<0) throw new NumberFormatException(); }
        catch(NumberFormatException e) { menuStatus.setText("યોગ્ય ભાવ દાખલ કરો."); return; }
        Map<String,Object> item=new HashMap<>();
        item.put("Category",category); item.put("Name",name); item.put("Price",price);
        item.put("Description",menuDescriptionInput.getText().toString().trim());
        item.put("ImageURL",menuImageInput.getText().toString().trim());
        item.put("Available",true);
        menuStatus.setText("સેવ થઈ રહ્યું છે…");
        CollectionReference ref=db.collection("menuItems");
        Task<Void> task;
        if(editingMenuId==null) {
            ref.add(item).addOnSuccessListener(doc -> {
                clearMenuForm(menuStatus); menuStatus.setText("નવી વસ્તુ મેનૂમાં ઉમેરાઈ ગઈ.");
                loadMenuItems(menuStatus);
            }).addOnFailureListener(e -> menuStatus.setText("સેવ થયું નથી: "+e.getMessage()));
        } else {
            ref.document(editingMenuId).update(item).addOnSuccessListener(v -> {
                clearMenuForm(menuStatus); menuStatus.setText("વસ્તુ અપડેટ થઈ ગઈ.");
                loadMenuItems(menuStatus);
            }).addOnFailureListener(e -> menuStatus.setText("અપડેટ થયું નથી: "+e.getMessage()));
        }
    }

    private void loadMenuItems(TextView menuStatus) {
        menuList.removeAllViews(); menuStatus.setText("મેનૂ લોડ થઈ રહ્યું છે…");
        db.collection("menuItems").get().addOnSuccessListener(snapshot -> {
            menuList.removeAllViews();
            if(snapshot.isEmpty()) menuList.addView(text("હજુ કોઈ વસ્તુ નથી.",14,muted,false));
            for(DocumentSnapshot itemDoc:snapshot.getDocuments()) {
                Map<String,Object> d=itemDoc.getData(); if(d==null) continue;
                LinearLayout card=vertical(); card.setBackgroundColor(0xFF1C1A16);
                String itemName=String.valueOf(d.getOrDefault("Name","નામ નથી"));
                String category=String.valueOf(d.getOrDefault("Category",""));
                String price=String.valueOf(d.getOrDefault("Price","0"));
                boolean available=!Boolean.FALSE.equals(d.get("Available"));
                card.addView(text(itemName+" — ₹"+price,16,gold,true));
                card.addView(text(category+" • "+(available?"Available":"Unavailable"),13,muted,false));
                LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
                Button edit=button("Edit"); Button toggle=button(available?"Unavailable કરો":"Available કરો"); Button delete=button("Delete");
                row.addView(edit,new LinearLayout.LayoutParams(0,-2,1));
                row.addView(toggle,new LinearLayout.LayoutParams(0,-2,1));
                row.addView(delete,new LinearLayout.LayoutParams(0,-2,1)); card.addView(row);
                edit.setOnClickListener(v -> {
                    editingMenuId=itemDoc.getId();
                    menuCategoryInput.setText(category); menuNameInput.setText(itemName);
                    menuPriceInput.setText(price);
                    menuDescriptionInput.setText(String.valueOf(d.getOrDefault("Description","")));
                    menuImageInput.setText(String.valueOf(d.getOrDefault("ImageURL","")));
                    menuStatus.setText("હવે વિગતો બદલીને 'વસ્તુ સેવ કરો' દબાવો.");
                    menuNameInput.requestFocus();
                });
                toggle.setOnClickListener(v -> {
                    itemDoc.getReference().update("Available",!available)
                      .addOnSuccessListener(x -> loadMenuItems(menuStatus))
                      .addOnFailureListener(e -> menuStatus.setText("સ્થિતિ બદલી નથી: "+e.getMessage()));
                });
                delete.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                    .setTitle("વસ્તુ કાઢી નાખવી છે?")
                    .setMessage(itemName+" મેનૂમાંથી કાયમી કાઢી નાખશો?")
                    .setNegativeButton("રદ કરો",null)
                    .setPositiveButton("Delete",(dialog,which) -> itemDoc.getReference().delete()
                        .addOnSuccessListener(x -> { menuStatus.setText("વસ્તુ કાઢી નાખી."); loadMenuItems(menuStatus); })
                        .addOnFailureListener(e -> menuStatus.setText("Delete થયું નથી: "+e.getMessage())))
                    .show());
                menuList.addView(card);
                View gap=new View(this); menuList.addView(gap,new LinearLayout.LayoutParams(1,10));
            }
            menuStatus.setText("કુલ "+snapshot.size()+" વસ્તુઓ. ફેરફાર ગ્રાહક મેનૂમાં Firestore sync પછી દેખાશે.");
        }).addOnFailureListener(e -> menuStatus.setText("મેનૂ લોડ થયું નથી: "+e.getMessage()));
    }

    private void setStatus(String message) { if(status!=null) status.setText(message); }
    private void listenOrders() {
        if(ordersListener!=null) ordersListener.remove();
        ordersListener=db.collection("orders").addSnapshotListener((snap,error)->{
            if(error!=null){setStatus("ઓર્ડર લોડ ભૂલ: "+error.getMessage());return;}
            if(snap==null)return;
            latestOrders=new ArrayList<>(snap.getDocuments());
            Collections.sort(latestOrders,(a,b)->{
                Date da=a.getTimestamp("createdAt")==null?new Date(0):a.getTimestamp("createdAt").toDate();
                Date dbb=b.getTimestamp("createdAt")==null?new Date(0):b.getTimestamp("createdAt").toDate();
                return dbb.compareTo(da);
            });
            long pending=0; for(DocumentSnapshot d:latestOrders){
                String ps=d.getString("printStatus");
                if(!"Printed".equalsIgnoreCase(ps)) pending++;
            }
            orderCount.setText("કુલ ઓર્ડર: "+latestOrders.size());
            pendingCount.setText("પ્રિન્ટ બાકી: "+pending);
            renderOrders();
        });
    }

    private void renderOrders() {
        if(orderList==null)return; orderList.removeAllViews();
        int shown=0;
        for(DocumentSnapshot doc:latestOrders){
            String ps=doc.getString("printStatus");
            boolean isPrinted="Printed".equalsIgnoreCase(ps);
            if("NEW".equals(filter) && isPrinted)continue;
            if("PRINTED".equals(filter) && !isPrinted)continue;
            Map<String,Object> d=doc.getData(); if(d==null)continue;
            LinearLayout card=vertical(); card.setBackgroundColor(0xFF1C1A16);
            Object token=d.get("tokenNumber");
            card.addView(text("TOKEN #"+(token==null?"—":token),19,gold,true));
            card.addView(text("નામ: "+val(d.get("customerName"))+"   •   મોબાઇલ: "+val(d.get("mobile")),14,white,false));
            card.addView(text("કુલ: ₹"+val(d.get("total"))+"   •   ઓર્ડર: "+val(d.get("status")),14,white,false));
            card.addView(text("Print Status: "+(ps==null?"Pending":ps),14,isPrinted?0xFF8ED39A:gold,true));
            Object items=d.get("items");
            if(items instanceof List){
                for(Object obj:(List<?>)items) if(obj instanceof Map){
                    Map<?,?> item=(Map<?,?>)obj;
                    card.addView(text(val(item.get("name"))+(item.get("size")==null?"":" ("+val(item.get("size"))+")")+" × "+val(item.get("quantity"))+"  —  ₹"+val(item.get("lineTotal")),13,muted,false));
                }
            }
            orderList.addView(card);
            View gap=new View(this); orderList.addView(gap,new LinearLayout.LayoutParams(1,12));
            shown++;
            if(shown>=80)break;
        }
        if(shown==0)orderList.addView(text("આ ફિલ્ટરમાં કોઈ ઓર્ડર નથી.",14,muted,false));
    }
    private String val(Object v){return v==null?"":String.valueOf(v);}

    private void requestNeededPermissions() {
        ArrayList<String> ask=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)ask.add(Manifest.permission.BLUETOOTH_CONNECT);
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)ask.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!ask.isEmpty())requestPermissions(ask.toArray(new String[0]),PERMISSION_REQUEST);
    }
    private boolean canConnect(){return Build.VERSION.SDK_INT<31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private void loadDevices(){
        if(bluetooth==null){printerStatus.setText("આ મોબાઇલમાં Bluetooth નથી.");return;}
        if(!canConnect()){printerStatus.setText("Bluetooth permission આપો.");return;}
        paired.clear(); ArrayList<String> names=new ArrayList<>();
        try{for(BluetoothDevice d:bluetooth.getBondedDevices()){paired.add(d);names.add(d.getName()+" — "+d.getAddress());}}
        catch(SecurityException e){printerStatus.setText("Bluetooth permission જરૂરી છે.");}
        if(names.isEmpty())names.add("પહેલાં Android Settingsમાં Printer Pair કરો");
        devices.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));
        String saved=getSharedPreferences("cafe_print",MODE_PRIVATE).getString("printer_address",null);
        printerStatus.setText(saved==null?"Paired printer પસંદ કરો.":"Saved printer: "+saved);
    }
    private void saveDevice(){
        if(paired.isEmpty() || devices.getSelectedItemPosition()>=paired.size()){printerStatus.setText("પહેલાં Android Bluetooth Settingsમાં printer Pair કરો.");return;}
        BluetoothDevice d=paired.get(devices.getSelectedItemPosition());
        getSharedPreferences("cafe_print",MODE_PRIVATE).edit().putString("printer_address",d.getAddress()).apply();
        printerStatus.setText("Printer સેવ થયું: "+d.getName());
    }
    private void startPrinting(){
        if(auth.getCurrentUser()==null){setStatus("પહેલાં Admin Login કરો.");return;}
        String address=getSharedPreferences("cafe_print",MODE_PRIVATE).getString("printer_address",null);
        if(address==null){setStatus("પહેલાં Bluetooth Printer સેવ કરો.");return;}
        if(Build.VERSION.SDK_INT>=31&&!canConnect()){requestNeededPermissions();return;}
        Intent i=new Intent(this,OrderPrintService.class);
        try{if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);setStatus("Auto Print ચાલુ કરવાની વિનંતી મોકલી. ઉપરની notification તપાસો.");}
        catch(Exception e){setStatus("Service શરૂ થઈ નથી: "+e.getMessage());}
    }
    @Override protected void onDestroy(){if(ordersListener!=null)ordersListener.remove();super.onDestroy();}
}
