package sk.housenail.manager;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.HashMap;
import java.util.Locale;

public final class LoginActivity extends Activity {
    private static final int GREEN=Color.rgb(36,112,87), INK=Color.rgb(28,82,69), PAPER=Color.rgb(246,251,249);
    private static final HashMap<String,Long> COOLDOWNS=new HashMap<>();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private EditText email,password;
    private TextView error;
    private Button submit,show,recovery;
    private boolean working,shown,success;
    private long generation=-1;
    private final Runnable tick=new Runnable(){public void run(){update();if(!isDestroyed()&&!isFinishing())handler.postDelayed(this,1000);}};
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(PAPER);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(22),dp(26),dp(22),dp(24));
        scroll.addView(root,new ScrollView.LayoutParams(-1,-2));setContentView(scroll);
        TextView brand=text("HOUSE NAIL · MANAGER",12,GREEN);brand.setTypeface(Typeface.DEFAULT,Typeface.BOLD);brand.setLetterSpacing(.16f);root.addView(brand);
        TextView title=text("Đăng nhập",30,INK);title.setTypeface(Typeface.create("serif",Typeface.BOLD));add(root,title,6);
        add(root,text("Dùng tài khoản HouseNail của chủ tiệm hoặc nhân viên.",14,INK),6);
        add(root,label("Email"),24);email=field("email@example.com",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);add(root,email,8);
        add(root,label("Mật khẩu"),16);
        LinearLayout pass=new LinearLayout(this);pass.setGravity(Gravity.CENTER_VERTICAL);
        password=field("Mật khẩu HouseNail",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.addView(password,new LinearLayout.LayoutParams(0,dp(54),1f));
        show=new Button(this);show.setText("Hiện");show.setAllCaps(false);show.setOnClickListener(v->{shown=!shown;password.setInputType(InputType.TYPE_CLASS_TEXT|(shown?InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:InputType.TYPE_TEXT_VARIATION_PASSWORD));password.setSelection(password.length());show.setText(shown?"Ẩn":"Hiện");});
        pass.addView(show);add(root,pass,8);
        error=text("",13,Color.rgb(170,52,48));add(root,error,12);
        submit=new Button(this);submit.setAllCaps(false);submit.setTextColor(Color.WHITE);submit.setBackground(bg(GREEN,13));submit.setText("Đăng nhập");submit.setOnClickListener(v->login());add(root,submit,14);
        recovery=new Button(this);recovery.setAllCaps(false);recovery.setText("Quên mật khẩu?");recovery.setTextColor(GREEN);recovery.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Khôi phục quyền truy cập")
            .setMessage("Nhân viên: liên hệ chủ tiệm để đặt lại mật khẩu trong quản lý nhân viên.\n\nChủ tiệm: dùng quy trình khôi phục quản trị của HouseNail hoặc liên hệ quản trị hệ thống để xác minh quyền sở hữu.\n\nKhông dùng OTP của app khách để khôi phục tài khoản quản lý.").setPositiveButton("Đóng",null).show());add(root,recovery,12);
        add(root,text("Mật khẩu chỉ dùng để tạo mã xác thực và không được lưu trong ứng dụng.",12,INK),12);
        TextWatcher watcher=new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){update();}public void afterTextChanged(Editable e){}};
        email.addTextChangedListener(watcher);password.addTextChangedListener(watcher);handler.post(tick);
    }
    private void login(){
        if(working||remaining()>0)return;
        final String user=email.getText().toString().trim().toLowerCase(Locale.ROOT);
        final String secret=password.getText().toString();
        if(!user.contains("@")||secret.isEmpty()){error.setText("Vui lòng nhập email và mật khẩu.");return;}
        working=true;error.setText("");generation=HNNativeSession.beginLogin();HNVerifiedCache.clear();
        final long request=generation;update();
        new Thread(()->{
            String message=null;int cooldown=0;
            try{new ApiClient().login(user,secret,request);}
            catch(ApiClient.RateLimitException e){cooldown=e.seconds;message=e.getMessage();}
            catch(Exception e){message=e.getMessage()==null?"Không đăng nhập được. Vui lòng thử lại.":e.getMessage();}
            final String result=message;final int wait=cooldown;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()){HNNativeSession.cancelLogin(request);return;}
                working=false;password.setText("");
                if(result==null){success=true;COOLDOWNS.remove(user);setResult(RESULT_OK);finish();}
                else{HNNativeSession.cancelLogin(request);generation=-1;if(wait>0)COOLDOWNS.put(user,SystemClock.elapsedRealtime()+wait*1000L);error.setText(result);update();}
            });
        },"HN-native-login").start();
    }
    private int remaining(){String user=email.getText().toString().trim().toLowerCase(Locale.ROOT);Long until=COOLDOWNS.get(user);return until==null?0:(int)Math.max(0,(until-SystemClock.elapsedRealtime()+999)/1000);}
    private void update(){
        if(submit==null)return;int n=remaining();
        submit.setEnabled(!working&&n==0&&email.length()>0&&password.length()>0);
        submit.setAlpha(submit.isEnabled()?1f:.55f);submit.setText(working?"Đang đăng nhập…":n>0?String.format(Locale.ROOT,"Thử lại sau %02d:%02d",n/60,n%60):"Đăng nhập");
        email.setEnabled(!working);password.setEnabled(!working);show.setEnabled(!working);recovery.setEnabled(!working);
    }
    @Override protected void onDestroy(){handler.removeCallbacksAndMessages(null);if(!success&&generation>=0)HNNativeSession.cancelLogin(generation);if(password!=null)password.setText("");super.onDestroy();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(String s,int size,int color){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);return v;}
    private TextView label(String s){TextView v=text(s,14,INK);v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private EditText field(String hint,int type){EditText v=new EditText(this);v.setHint(hint);v.setTextSize(15);v.setTextColor(INK);v.setInputType(type);v.setSingleLine(true);v.setPadding(dp(12),dp(10),dp(12),dp(10));v.setBackground(bg(Color.WHITE,10));v.setMinHeight(dp(54));v.setSaveEnabled(false);return v;}
    private void add(LinearLayout parent,View child,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);parent.addView(child,p);}
}
