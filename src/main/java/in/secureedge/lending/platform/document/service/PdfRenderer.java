package in.secureedge.lending.platform.document.service;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Renders document templates (src/main/resources/templates/documents/*.html, Thymeleaf, XHTML) to PDF
 * with OpenHTMLtoPDF. Noto Sans (SIL OFL, bundled) is embedded so the rupee sign and Indian names render.
 * Templates must be well-formed XHTML; keep CSS simple (CSS 2.1 + paged media).
 */
@Component
class PdfRenderer {

    private final SpringTemplateEngine engine;
    private final Path regular;
    private final Path bold;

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
    }

    byte[] render(String template, Map<String, Object> model) {
        String html = engine.process(template, new Context(Locale.ENGLISH, model));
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
