package in.secureedge.lending.platform.document.service;

import com.openhtmltopdf.java2d.api.FSPage;
import com.openhtmltopdf.java2d.api.FSPageProcessor;
import com.openhtmltopdf.java2d.api.Java2DRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import de.rototor.pdfbox.graphics2d.PdfBoxGraphics2D;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.util.Matrix;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Renders document templates (src/main/resources/templates/documents/*.html, Thymeleaf, XHTML) to PDF.
 *
 * <ul>
 * <li>English ({@code en}): OpenHTMLtoPDF with Noto Sans embedded - selectable, searchable text.</li>
 * <li>Hindi ({@code hi}, task 36): PDF text engines do not shape Devanagari correctly (matras and conjuncts break), so
 * the page is laid out by OpenHTMLtoPDF's Java2D renderer - the JDK's text layout shapes Devanagari - and drawn into
 * the PDF as vector outlines through pdfbox-graphics2d. Crisp at any zoom and prints correctly, but the text cannot be
 * selected or searched; the English document stays the legal master for text checks.</li>
 * </ul>
 * Noto Sans and Noto Sans Devanagari (SIL OFL, bundled) render the rupee sign and Indian names. Templates must be
 * well-formed XHTML; keep CSS simple (CSS 2.1 + paged media).
 */
@Component
class PdfRenderer {

    static final  String HINDI = "hi";

    private final SpringTemplateEngine engine;
    private final Path regular;
    private final Path bold;
    private final Path devanagari;
    private final Path devanagariBold;

    PdfRenderer() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/documents/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.XML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(true);
        this.engine = new SpringTemplateEngine(); // SpEL expressions (no OGNL dependency)
        this.engine.setTemplateResolver(resolver);
        this.regular = extract("fonts/NotoSans-Regular.ttf");
        this.bold = extract("fonts/NotoSans-Bold.ttf");
        this.devanagari = extract("fonts/NotoSansDevanagari-Regular.ttf");
        this.devanagariBold = extract("fonts/NotoSansDevanagari-Bold.ttf");
        registerWithJava2d(regular, bold, devanagari, devanagariBold);
    }

    byte[] render(String template, Map<String, Object> model) {
        return render(template, model, "en");
    }

    byte[] render(String template, Map<String, Object> model, String language) {
        boolean hindi = HINDI.equals(language);
        String html = engine.process(template, new Context(hindi ? Locale.forLanguageTag("hi-IN") : Locale.ENGLISH, model));
        return hindi ? renderVector(template, html) : renderText(template, html);
    }

    private byte[] renderText(String template, String html) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.useFastMode();
            b.useFont(regular.toFile(), "Noto Sans", 400, PdfRendererBuilder.FontStyle.NORMAL, true);
            b.useFont(bold.toFile(), "Noto Sans", 700, PdfRendererBuilder.FontStyle.NORMAL, true);
            b.withHtmlContent(html, null);
            b.toStream(out);
            b.run();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("PDF rendering failed for template " + template, e);
        }
    }

    /** Java2D layout (correct Devanagari shaping) drawn page by page as vector graphics into an A4 PDF. */
    private byte[] renderVector(String template, String html) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Java2DRendererBuilder b = new Java2DRendererBuilder();
            b.useFastMode();
            b.useFont(devanagari.toFile(), "Noto Sans Devanagari", 400, Java2DRendererBuilder.FontStyle.NORMAL, true);
            b.useFont(devanagariBold.toFile(), "Noto Sans Devanagari", 700, Java2DRendererBuilder.FontStyle.NORMAL, true);
            b.useFont(regular.toFile(), "Noto Sans", 400, Java2DRendererBuilder.FontStyle.NORMAL, true);
            b.useFont(bold.toFile(), "Noto Sans", 700, Java2DRendererBuilder.FontStyle.NORMAL, true);
            b.withHtmlContent(html, null);
            b.toPageProcessor(new VectorPages(doc));
            b.runPaged();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("PDF rendering failed for template " + template, e);
        }
    }

    /** One A4 PDF page per laid-out page: the page's Graphics2D draws into a form XObject placed on the PDF page. */
    private static final class VectorPages implements FSPageProcessor {

        private final PDDocument doc;

        VectorPages(PDDocument doc) {
            this.doc = doc;
        }

        @Override
        public FSPage createPage(int zeroBasedPageNumber, int width, int height) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try {
                return new VectorPage(doc, page, new PdfBoxGraphics2D(doc, width, height), width, height);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void finishPage(FSPage page) {
            ((VectorPage) page).finish();
        }
    }

    private record VectorPage(PDDocument doc, PDPage page, PdfBoxGraphics2D graphics, int width, int height) implements FSPage {

        @Override
        public Graphics2D getGraphics() {
            return graphics;
        }

        void finish() {
            graphics.dispose();
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.transform(Matrix.getScaleInstance(PDRectangle.A4.getWidth() / width, PDRectangle.A4.getHeight() / height));
                cs.drawForm(graphics.getXFormObject());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** The Java2D renderer measures text with AWT fonts; make the bundled fonts known to AWT (headless is fine). */
    private static void registerWithJava2d(Path... fonts) {
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        for (Path f : fonts) {
            try {
                ge.registerFont(Font.createFont(Font.TRUETYPE_FONT, f.toFile()));
            } catch (FontFormatException | IOException e) {
                throw new IllegalStateException("Cannot load font " + f, e);
            }
        }
    }

    /** Fonts are inside the JAR; the renderer needs files, so copy them once to a temp dir. */
    private static Path extract(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            Path tmp = Files.createTempFile("se-font-", ".ttf");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            tmp.toFile().deleteOnExit();
            return tmp;
        } catch (IOException e) {
            throw new UncheckedIOException("Missing font " + resource, e);
        }
    }
}
