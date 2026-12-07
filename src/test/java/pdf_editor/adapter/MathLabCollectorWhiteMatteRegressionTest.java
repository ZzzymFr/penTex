package pdf_editor.adapter;

import history.data_access.FileHistoryRepository;
import history.use_case.HistoryInteractor;
import org.junit.jupiter.api.Test;
import pdf_editor.use_case.MaterialStore;
import view.SwingUiThread;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class MathLabCollectorWhiteMatteRegressionTest {
    @Test void archivedWhiteBackedGraphMatchesCanvasTransferWithoutOutwardRenderingDependency() throws Exception {
        var dir = Files.createTempDirectory("collector-white-matte-");
        try {
            var history = new HistoryInteractor(new FileHistoryRepository(dir));
            BufferedImage chart = chartWithWhiteMatte();
            byte[] archived = PngImages.encode(chart).png();
            history.recordInk("Handwritten notes", archived, chart.getWidth(), chart.getHeight());

            BufferedImage canvasVersion = WhiteMatteNormalizer.removeWhiteMatte(chart);
            var canvasPng = PngImages.encode(canvasVersion);

            var store = new MaterialStore();
            new MathLabCollector(store, history, SwingUiThread.INSTANCE);
            SwingUtilities.invokeAndWait(() -> store.archive(store.addGraph("", canvasPng)));

            assertEquals(1, history.list().size(), "The canvas handoff should refresh the archived image instead of duplicating it");
            assertNotNull(ImageIO.read(new ByteArrayInputStream(history.list().get(0).png())));
        } finally {
            try (var walk = Files.walk(dir)) {
                for (var path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static BufferedImage chartWithWhiteMatte() {
        BufferedImage chart = new BufferedImage(80, 50, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < chart.getHeight(); y++) {
            for (int x = 0; x < chart.getWidth(); x++) {
                chart.setRGB(x, y, Color.WHITE.getRGB());
            }
        }
        chart.setRGB(21, 24, Color.BLUE.getRGB());
        chart.setRGB(22, 24, new Color(200, 200, 200).getRGB());
        return chart;
    }
}
