package com.obs.livevr;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// Painel pequeno só com o chat da live, aberto como janela separada
// (painel espacial do Horizon OS) para deixar ao lado do jogo: só
// mostra as últimas mensagens, sem campo para digitar e sem capturar
// os controles do jogo. Quem posiciona/redimensiona é a pessoa, com
// os controles do próprio Quest.
public class ChatActivity extends Activity implements ChatReader.Listener {
    private TextView tvStatus;
    private TextView tvMessages;
    private ScrollView scroll;
    private final StringBuilder log = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 24, 28, 24);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(7, 42, 54), Color.rgb(24, 18, 46)});
        root.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("💬 Chat da live");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(120, 225, 255));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        tvStatus = new TextView(this);
        String status = ChatReader.get().lastStatus();
        tvStatus.setText(status.isEmpty()
                ? "Aguardando o chat conectar..."
                : status);
        tvStatus.setTextSize(15);
        tvStatus.setTextColor(Color.rgb(255, 214, 90));
        tvStatus.setPadding(0, 8, 0, 8);
        root.addView(tvStatus);

        for (String line : ChatReader.get().historySnapshot()) {
            log.append(line).append("\n");
        }
        tvMessages = new TextView(this);
        tvMessages.setText(log.length() > 0 ? log.toString()
                : "Ainda sem mensagens. Quando alguém escrever no chat "
                + "da live, aparece aqui.");
        tvMessages.setTextSize(19);
        tvMessages.setTextColor(Color.WHITE);
        tvMessages.setLineSpacing(6, 1.15f);
        scroll = new ScrollView(this);
        scroll.addView(tvMessages);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = new TextView(this);
        hint.setText("Arraste este painel para o canto da visão e ajuste "
                + "o tamanho com os controles do Quest. Ele só mostra o "
                + "chat: não captura os controles do jogo.");
        hint.setTextSize(13);
        hint.setTextColor(Color.LTGRAY);
        hint.setPadding(0, 10, 0, 6);
        root.addView(hint);

        Button btClose = new Button(this);
        btClose.setText("Fechar chat flutuante");
        btClose.setTextSize(17);
        btClose.setAllCaps(false);
        btClose.setTextColor(Color.WHITE);
        btClose.setTypeface(Typeface.DEFAULT_BOLD);
        btClose.setMinHeight(76);
        btClose.setClickable(true);
        btClose.setFocusable(true);
        GradientDrawable buttonBg = new GradientDrawable();
        buttonBg.setColor(Color.rgb(16, 92, 112));
        buttonBg.setCornerRadius(24);
        buttonBg.setStroke(2, Color.rgb(70, 180, 205));
        btClose.setBackground(buttonBg);
        btClose.setOnClickListener(v -> finish());
        root.addView(btClose, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        ChatReader.get().addListener(this);
        scrollToBottom();
    }

    private void scrollToBottom() {
        if (scroll == null) return;
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    @Override
    public void onMessage(String user, String text) {
        runOnUiThread(() -> {
            log.append(user).append(": ").append(text).append("\n");
            if (log.length() > 6000) {
                log.delete(0, log.length() - 6000);
            }
            tvMessages.setText(log.toString());
            scrollToBottom();
        });
    }

    @Override
    public void onChatStatus(String text) {
        runOnUiThread(() -> tvStatus.setText(text));
    }

    @Override
    protected void onDestroy() {
        ChatReader.get().removeListener(this);
        super.onDestroy();
    }
}
