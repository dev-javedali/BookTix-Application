package com.booktix.cinema;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;

final class TicketRenderer {
    private static final DateTimeFormatter TIME = DateTimeFormatter
            .ofPattern("EEE, dd MMM yyyy   HH:mm 'PKT'", Locale.ENGLISH).withZone(ZoneId.of("Asia/Karachi"));

    private static BufferedImage qr(String code) throws IOException {
        try {
            var bits = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 480, 480);
            var image = new BufferedImage(480, 480, BufferedImage.TYPE_BYTE_BINARY);
            for (int y=0; y<480; y++) {
                for (int x=0; x<480; x++) image.setRGB(x, y, bits.get(x,y) ? Color.BLACK.getRGB() : Color.WHITE.getRGB());
            }
            return image;
        } catch (WriterException e) {
            throw new IOException("Unable to render QR", e);
        }
    }

    static byte[] png(String code) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(qr(code), "png", out);
        return out.toByteArray();
    }

    private static void line(Graphics2D g, String text, int y, int size) {
        var font = new Font(Font.SANS_SERIF, Font.BOLD, size);
        while (size > 18 && g.getFontMetrics(font).stringWidth(text) > 960)
            font = font.deriveFont((float)--size);
        g.setFont(font);
        var metrics = g.getFontMetrics();
        if (metrics.stringWidth(text)>960) {
            while (metrics.stringWidth(text + "…")>960) text = text.substring(0,text.length()-1);
            text += "…";
        }
        g.drawString(text, (1080-metrics.stringWidth(text))/2, y);
    }

    static byte[] pdf(TicketService.Pass pass, String code) throws IOException {
        BufferedImage image = new BufferedImage(1080, 1440, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 1080, 1440);
            g.setColor(new Color(0x182942));
            g.fillRect(0, 0, 1080, 170);
            g.setColor(Color.WHITE);
            line(g, "BookTix   /   CINEMA PASS", 105, 50);
            g.setColor(new Color(0x182942));
            line(g, pass.title(), 290, 62);
            line(g, pass.city() + "  ·  " + pass.branch(), 375, 36);
            line(g, TIME.format(pass.start()), 445, 36);
            line(g, pass.screen() + "  /  Seat " + pass.seat(), 565, 54);
            g.drawImage(qr(code), 300, 620, null);
            line(g, "Booking #" + pass.booking() + "   ·   " + pass.status() + " at download", 1180, 34);
            line(g, "One seat, one entry. Present this code at the door.", 1290, 30);
            line(g, "Admission requires live verification.", 1350, 30);
        } finally {
            g.dispose();
        }
        try (var document = new PDDocument()) {
            var page = new PDPage(new PDRectangle(432,576));
            document.addPage(page);
            try (var stream = new PDPageContentStream(document,page)) {
                stream.drawImage(LosslessFactory.createFromImage(document,image),0,0,432,576);
            }
            var out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
