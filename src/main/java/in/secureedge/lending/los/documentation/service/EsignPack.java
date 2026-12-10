package in.secureedge.lending.los.documentation.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;

/** Joins the documents the borrower signs once with Aadhaar eSign (agreement, DP note, schedule of charges - task 36). */
final class EsignPack {

    private EsignPack() {
    }

    static byte[] merge(List<byte[]> pdfs) {
        PDFMergerUtility merger = new PDFMergerUtility();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (byte[] pdf : pdfs) {
                Loader.loadPDF(pdf).close(); // fail fast on a damaged part
                merger.addSource(new RandomAccessReadBuffer(pdf));
            }
            merger.setDestinationStream(out);
            merger.mergeDocuments(null);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot build the eSign pack", e);
        }
    }
}
