package app.scanpost;

import android.graphics.BitmapFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/** Places each already-oriented JPEG on one PDF page without decoding or recompressing it. */
final class PdfPages {
    private final FileOutputStream file;
    private final BufferedOutputStream output;
    private final long[] offsets;
    private long pos;

    private PdfPages(FileOutputStream file, int pages) {
        this.file = file;
        this.output = new BufferedOutputStream(file);
        this.offsets = new long[3 + 3 * pages];
    }
    static void write(File[] pages, File dest) throws IOException {
        try (FileOutputStream stream = new FileOutputStream(dest)) {
            new PdfPages(stream, pages.length).document(pages);
        }
    }
    private void text(String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.ISO_8859_1);
        output.write(bytes);
        pos += bytes.length;
    }
    private void object(int id) throws IOException {
        offsets[id] = pos;
        text(id + " 0 obj\n");
    }
    private void document(File[] pages) throws IOException {
        text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
        object(1);
        text("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        object(2);
        text("<< /Type /Pages /Count " + pages.length + " /Kids [");
        for (int i = 0; i < pages.length; i++) text((3 + i * 3) + " 0 R ");
        text("] >>\nendobj\n");
        for (int i = 0; i < pages.length; i++) page(pages[i], 3 + i * 3);
        long start = pos;
        text("xref\n0 " + offsets.length + "\n0000000000 65535 f \n");
        for (int i = 1; i < offsets.length; i++) text(String.format(Locale.ROOT,"%010d 00000 n \n",offsets[i]));
        text("trailer\n<< /Size " + offsets.length + " /Root 1 0 R >>\nstartxref\n" + start + "\n%%EOF\n");
        output.flush();
        file.getFD().sync();
    }
    private void page(File image, int id) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new ScanError("Cannot read page dimensions.");
        double scale = 792.0 / Math.max(bounds.outWidth, bounds.outHeight);
        int w = Math.max(1, (int)Math.round(bounds.outWidth * scale));
        int h = Math.max(1, (int)Math.round(bounds.outHeight * scale));
        object(id);
        text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + w + " " + h + "] /Resources << /XObject << /Photo "
                + (id+1) + " 0 R >> >> /Contents " + (id+2) + " 0 R >>\nendobj\n");
        object(id+1);
        text("<< /Type /XObject /Subtype /Image /Width " + bounds.outWidth + " /Height " + bounds.outHeight
                + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + image.length() + " >>\nstream\n");
        pos += Files.copy(image.toPath(), output);
        text("\nendstream\nendobj\n");
        object(id+2);
        String paint = "q " + w + " 0 0 " + h + " 0 0 cm /Photo Do Q\n";
        text("<< /Length " + paint.length() + " >>\nstream\n" + paint + "endstream\nendobj\n");
    }
}
