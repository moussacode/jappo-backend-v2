package sn.jappo.assistant.app;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** L'assistant lit le texte des PDF, des documents Word et des présentations PowerPoint. */
class DocumentTextTest {

    @Test
    void lit_un_pdf() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument pdf = new PDDocument()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 700);
                content.showText("Synthese des 10 entretiens clients");
                content.endText();
            }
            pdf.save(out);
        }
        assertThat(DocumentText.extract(new ByteArrayInputStream(out.toByteArray()))).contains("Synthese des 10 entretiens clients");
    }

    @Test
    void lit_un_document_word() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XWPFDocument doc = new XWPFDocument()) {
            doc.createParagraph().createRun().setText("Le problème : les tailleurs ne tiennent pas les délais.");
            doc.createParagraph().createRun().setText("Cible : femmes actives de 25 à 45 ans.");
            doc.write(out);
        }
        String text = DocumentText.extract(new ByteArrayInputStream(out.toByteArray()));
        assertThat(text).contains("tailleurs ne tiennent pas les délais", "femmes actives");
    }

    @Test
    void lit_une_presentation_powerpoint() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XMLSlideShow deck = new XMLSlideShow()) {
            XSLFSlide slide = deck.createSlide();
            XSLFTextBox box = slide.createTextBox();
            box.setText("Pitch AgriFresh : des légumes frais livrés chaque matin");
            deck.write(out);
        }
        assertThat(DocumentText.extract(new ByteArrayInputStream(out.toByteArray()))).contains("Pitch AgriFresh");
    }
}
