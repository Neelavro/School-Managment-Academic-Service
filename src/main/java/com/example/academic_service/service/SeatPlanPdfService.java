package com.example.academic_service.service;

import com.example.academic_service.region.Words;
import com.example.academic_service.region.Region;
import com.example.academic_service.region.RegionService;
import com.example.academic_service.dto.EnrollmentResponseDto;
import com.example.academic_service.entity.Enrollment;
import com.example.academic_service.entity.ExamClassRoomAssignment;
import com.example.academic_service.entity.SystemSettings;
import com.example.academic_service.repository.EnrollmentRepository;
import com.example.academic_service.repository.EnrollmentSpecification;
import com.example.academic_service.repository.ExamClassRoomAssignmentRepository;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.Margin;
import com.microsoft.playwright.options.WaitUntilState;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SeatPlanPdfService {

    private static final int COLS           = 2;
    private static final int ROWS           = 3;
    private static final int CARDS_PER_PAGE = COLS * ROWS;
    private static final int PAGE_PAD       = 10;
    private static final int CARD_W         = 357;
    private static final int CARD_H         = 265;

    private final EnrollmentRepository enrollmentRepository;
    private final ExamClassRoomAssignmentRepository roomAssignmentRepository;
    private final SystemSettingsService systemSettingsService;

    /** Bundled logo, used only when Institute Setup has no logo. */
    private String bundledLogoBase64;

    @PostConstruct
    public void init() {
        try {
            InputStream is = getClass().getResourceAsStream("/static/logo.png");
            bundledLogoBase64 = "data:image/png;base64,"
                    + Base64.getEncoder().encodeToString(is.readAllBytes());
        } catch (Exception e) {
            bundledLogoBase64 = "";
            System.err.println("Warning: Could not load logo image. " + e.getMessage());
        }
    }

    private String settingsLogoBase64(String url) {
        if (url == null || url.isBlank()) return "";
        try {
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(readImageBytes(url));
        } catch (Exception e) {
            System.err.println("Warning: Could not load logo from " + url + ": " + e.getMessage());
            return "";
        }
    }

    public List<EnrollmentResponseDto> fetchEnrollments(
            Integer academicYearId, Integer classId, Long sectionId, Integer shiftId,
            Integer genderSectionId, Integer groupId, Integer startRoll, Integer endRoll
    ) {
        Specification<Enrollment> spec = EnrollmentSpecification.filter(
                academicYearId, classId, sectionId, shiftId, genderSectionId,
                groupId, true, null, startRoll, endRoll);
        return enrollmentRepository.findAll(spec).stream()
                .filter(e -> e.getStudent() != null)
                .map(e -> EnrollmentResponseDto.from(e, e.getStudent()))
                .collect(Collectors.toList());
    }

    // Map<enrollmentId, roomName> for enrollments whose classRoll falls inside a
    // room's [startRoll, endRoll]. Also returns a sort key (startRoll of that
    // room) so students of the same room stay together.
    public RoomAssignmentIndex buildRoomIndex(Integer routineId, Integer classId) {
        if (routineId == null || classId == null) return RoomAssignmentIndex.empty();
        List<ExamClassRoomAssignment> assignments = roomAssignmentRepository
                .findByExamRoutineIdAndExamClassId(routineId, classId);
        return new RoomAssignmentIndex(assignments);
    }

    private static final String IMAGE_FOLDER = "/var/www/student-service-images/";

    private byte[] readImageBytes(String imageUrl) throws Exception {
        String filename = imageUrl.substring(imageUrl.lastIndexOf("/images/") + "/images/".length());
        java.nio.file.Path filePath = Paths.get(IMAGE_FOLDER + filename);
        if (Files.exists(filePath)) {
            return Files.readAllBytes(filePath);
        }
        return new URL(imageUrl).openStream().readAllBytes();
    }

    private String fetchAndCompressToBase64(String imageUrl) {
        int MAX_BYTES = 250 * 1024;
        try {
            byte[] rawBytes = readImageBytes(imageUrl);
            BufferedImage original = ImageIO.read(new java.io.ByteArrayInputStream(rawBytes));
            if (original == null) return "";

            try {
                com.drew.metadata.Metadata metadata = com.drew.imaging.ImageMetadataReader
                        .readMetadata(new java.io.ByteArrayInputStream(rawBytes));
                com.drew.metadata.exif.ExifIFD0Directory exif = metadata
                        .getFirstDirectoryOfType(com.drew.metadata.exif.ExifIFD0Directory.class);
                if (exif != null && exif.containsTag(com.drew.metadata.exif.ExifIFD0Directory.TAG_ORIENTATION)) {
                    int orientation = exif.getInt(com.drew.metadata.exif.ExifIFD0Directory.TAG_ORIENTATION);
                    int degrees = switch (orientation) {
                        case 3 -> 180;
                        case 6 -> 90;
                        case 8 -> 270;
                        default -> 0;
                    };
                    if (degrees != 0) {
                        boolean swap = (degrees == 90 || degrees == 270);
                        int newW = swap ? original.getHeight() : original.getWidth();
                        int newH = swap ? original.getWidth() : original.getHeight();
                        BufferedImage rotated = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
                        Graphics2D gr = rotated.createGraphics();
                        gr.translate(newW / 2.0, newH / 2.0);
                        gr.rotate(Math.toRadians(degrees));
                        gr.translate(-original.getWidth() / 2.0, -original.getHeight() / 2.0);
                        gr.drawImage(original, 0, 0, null);
                        gr.dispose();
                        original = rotated;
                    }
                }
            } catch (Exception exifEx) {
                System.err.println("Warning: Could not read EXIF, skipping rotation: " + exifEx.getMessage());
            }

            if (original.getWidth() > original.getHeight()) {
                int newW = original.getHeight();
                int newH = original.getWidth();
                BufferedImage rotated = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
                Graphics2D gr = rotated.createGraphics();
                gr.translate(newW / 2.0, newH / 2.0);
                gr.rotate(Math.toRadians(90));
                gr.translate(-original.getWidth() / 2.0, -original.getHeight() / 2.0);
                gr.drawImage(original, 0, 0, null);
                gr.dispose();
                original = rotated;
            }

            int targetW = 140;
            int targetH = (int) ((double) original.getHeight() / original.getWidth() * targetW);
            BufferedImage resized = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = resized.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(original, 0, 0, targetW, targetH, null);
            g.dispose();

            float quality = 0.85f;
            byte[] result = null;
            while (quality >= 0.30f) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageOutputStream ios = ImageIO.createImageOutputStream(baos);
                ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(quality);
                writer.setOutput(ios);
                writer.write(null, new IIOImage(resized, null, null), param);
                writer.dispose();
                ios.close();
                result = baos.toByteArray();
                if (result.length <= MAX_BYTES) break;
                quality -= 0.10f;
            }

            if (result == null || result.length == 0) return "";
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(result);
        } catch (Exception e) {
            System.err.println("Warning: Could not process student image: " + e.getMessage());
            return "";
        }
    }

    public byte[] generatePdf(List<EnrollmentResponseDto> enrollments,
                              String examName,
                              RoomAssignmentIndex roomIndex) {
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(
                    new BrowserType.LaunchOptions().setHeadless(true));
            Page page = browser.newPage();
            page.setContent(buildHtml(enrollments, examName, roomIndex),
                    new Page.SetContentOptions().setWaitUntil(WaitUntilState.NETWORKIDLE));
            byte[] pdf = page.pdf(new Page.PdfOptions()
                    .setPrintBackground(true)
                    .setFormat("A4")
                    .setLandscape(false)
                    .setMargin(new Margin()
                            .setTop(PAGE_PAD + "px")
                            .setBottom(PAGE_PAD + "px")
                            .setLeft(PAGE_PAD + "px")
                            .setRight(PAGE_PAD + "px")));
            browser.close();
            return pdf;
        }
    }

    private double estimateNameWidth(String name) {
        double total = 0;
        for (char c : name.toCharArray()) total += getCharWeight(c);
        return total;
    }

    private double getCharWeight(char c) {
        return switch (c) {
            case 'M', 'W'                                        -> 12.0;
            case 'D', 'G', 'H', 'K', 'N', 'O', 'Q', 'U',
                 'X', 'Y', 'Z'                                   -> 10.5;
            case 'A', 'B', 'C', 'E', 'F', 'J', 'L', 'P',
                 'R', 'S', 'T', 'V'                              -> 9.5;
            case 'm', 'w'                                        -> 11.0;
            case 'd', 'g', 'h', 'k', 'n', 'o', 'p', 'q',
                 'u', 'x', 'y', 'z'                              -> 8.5;
            case 'a', 'b', 'c', 'e', 'f', 'r', 's', 't', 'v'   -> 8.0;
            case 'I', '1'                                        -> 4.5;
            case 'i', 'j', 'l'                                   -> 4.0;
            case '.', ',', '!', '|', ':', ';'                    -> 4.0;
            case ' '                                             -> 4.5;
            case '-', '_'                                        -> 6.0;
            default                                              -> 8.5;
        };
    }

    private String buildHtml(List<EnrollmentResponseDto> enrollments,
                             String examName,
                             RoomAssignmentIndex roomIndex) {
        StringBuilder pages = new StringBuilder();
        StringBuilder currentPage = new StringBuilder();

        // School header from Institute Setup (system_settings), not hardcoded.
        SystemSettings settings = systemSettingsService.getSettings();
        Region region = RegionService.resolve(settings);
        String schoolName    = settings.getInstitutionName() != null ? settings.getInstitutionName() : "";
        String schoolAddress = settings.getAddress() != null ? settings.getAddress() : "";
        String heading       = settings.getHeading();
        String logoBase64    = settingsLogoBase64(settings.getLogoUrl());
        if (logoBase64.isEmpty()) logoBase64 = bundledLogoBase64;

        for (int i = 0; i < enrollments.size(); i++) {
            EnrollmentResponseDto s = enrollments.get(i);

            if (i > 0 && i % CARDS_PER_PAGE == 0) {
                pages.append("<div class=\"page\">").append(currentPage).append("</div>");
                currentPage = new StringBuilder();
            }

            String photoUrl = (s.getImage() != null && Boolean.TRUE.equals(s.getImage().getIsActive()))
                    ? fetchAndCompressToBase64(s.getImage().getImageUrl())
                    : "";
            String photoTag = photoUrl.isEmpty()
                    ? "<div class=\"photo-placeholder\">Photo</div>"
                    : "<img src=\"" + photoUrl + "\" style=\"width:100%;height:100%;object-fit:cover;\">";

            String logoTag = logoBase64.isEmpty()
                    ? ""
                    : "<img src=\"" + logoBase64 + "\" style=\"width:70px;height:70px;object-fit:contain;\">";

            String sectionLabel;
            if (s.getGenderSection() != null) {
                sectionLabel = Words.section(s.getGenderSection().getGenderName(),
                        s.getSection() != null ? s.getSection().getSectionName() : null);
            } else {
                sectionLabel = "N/A";
            }

            String className = s.getStudentClass() != null ? s.getStudentClass().getName() : "N/A";
            String shiftName = s.getShift() != null ? Words.groupTag(s.getShift().getName()) : "N/A";
            boolean showShift = Words.isBd() || (s.getShift() != null && shiftName != null);
            String groupName = s.getStudentGroup() != null ? s.getStudentGroup().getName() : null;
            String yearName  = s.getAcademicYear() != null ? s.getAcademicYear().getYearName() : "N/A";
            String roll      = s.getClassRoll() != null ? String.valueOf(s.getClassRoll()) : "N/A";
            String roomName  = roomIndex.roomNameFor(s.getClassRoll());

            String resolvedExamName = (examName != null && !examName.isBlank())
                    ? examName.toUpperCase() + " " + yearName
                    : "EXAM " + yearName;

            String nameEnglish = s.getNameEnglish() != null ? s.getNameEnglish() : "";
            double nameWidth   = estimateNameWidth(nameEnglish);
            String nameClass;
            if      (nameWidth <= 240) nameClass = "name-normal";
            else if (nameWidth <= 270) nameClass = "name-tight";
            else if (nameWidth <= 300) nameClass = "name-tighter";
            else                       nameClass = "name-squeeze";

            int rollRowSpan = 2 + (groupName != null ? 1 : 0) + (roomName != null ? 1 : 0);

            currentPage.append("<div class=\"card\">")
                    .append("<div class=\"card-header\">")
                    .append(heading != null && !heading.isBlank() ? "<div class=\"ac-arabic\">" + heading + "</div>" : "")
                    .append("<div class=\"school-name\">").append(schoolName).append("</div>")
                    .append("<div class=\"school-address\">").append(schoolAddress).append("</div>")
                    .append("</div>")
                    .append("<div class=\"top-row\">")
                    .append("<div class=\"photo-frame\">").append(photoTag).append("</div>")
                    .append("<div class=\"exam-bar\">")
                    .append("<div class=\"exam-bar-title\">" + Words.seatPlan() + "</div>")
                    .append("<div class=\"exam-bar-name\">").append(resolvedExamName).append("</div>")
                    .append("</div>")
                    .append("<div class=\"logo-box\">").append(logoTag).append("</div>")
                    .append("</div>")
                    .append("<div class=\"info-table-wrap\"><table class=\"info-table\">")
                    .append("<tr class=\"name-row\">")
                    .append("<td class=\"lbl\">Name</td>")
                    .append("<td class=\"sep\">:</td>")
                    .append("<td class=\"val name-val\" colspan=\"2\"><b class=\"").append(nameClass).append("\">").append(nameEnglish).append("</b></td>")
                    .append("</tr>")
                    .append("<tr>")
                    .append("<td class=\"lbl\">Student ID</td><td class=\"sep\">:</td><td class=\"val\">").append(s.getStudentSystemId()).append("</td>")
                    .append("<td rowspan=\"").append(rollRowSpan).append("\" class=\"roll-cell\">")
                    .append("<div class=\"roll-box\">")
                    .append("<div class=\"roll-title\">" + Words.rollNo() + "</div>")
                    .append("<div class=\"roll-number\">").append(roll).append("</div>")
                    .append("</div>")
                    .append("</td>")
                    .append("</tr>")
                    .append("<tr><td class=\"lbl\">" + region.classLabel() + (showShift ? " / Shift" : "") + "</td><td class=\"sep\">:</td><td class=\"val\"><b>").append(className).append(showShift ? " / " + shiftName : "").append("</b></td></tr>");

            if (groupName != null) {
                currentPage.append("<tr><td class=\"lbl\">" + Words.group() + "</td><td class=\"sep\">:</td><td class=\"val\"><b>").append(groupName).append("</b></td></tr>");
            }

            currentPage
                    .append("<tr><td class=\"lbl\">" + region.sectionLabel() + "</td><td class=\"sep\">:</td><td class=\"val\">").append(sectionLabel).append("</td></tr>");

            if (roomName != null) {
                currentPage.append("<tr><td class=\"lbl\">Room</td><td class=\"sep\">:</td><td class=\"val\"><b>").append(roomName).append("</b></td></tr>");
            }

            currentPage.append("</table></div>")
                    .append("</div>");
        }

        pages.append("<div class=\"page\">").append(currentPage).append("</div>");

        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><style>"
                + getCss()
                + "</style></head><body>"
                + pages
                + "</body></html>";
    }

    private String getCss() {
        return "* { box-sizing: border-box; margin: 0; padding: 0; }"
                + "body { background: #fff; font-family: Arial, sans-serif; }"
                + ".page {"
                + "  width: " + (794 - 2 * PAGE_PAD) + "px;"
                + "  height: " + (1123 - 2 * PAGE_PAD) + "px;"
                + "  display: flex;"
                + "  flex-wrap: wrap;"
                + "  justify-content: space-between;"
                + "  align-content: space-evenly;"
                + "  page-break-after: always;"
                + "  break-after: page;"
                + "  overflow: hidden;"
                + "}"
                + ".card {"
                + "  width: " + CARD_W + "px;"
                + "  height: " + CARD_H + "px;"
                + "  border: 2px solid #000;"
                + "  padding: 5px 7px;"
                + "  display: flex;"
                + "  flex-direction: column;"
                + "  overflow: hidden;"
                + "}"
                + ".card-header { text-align: center; margin-bottom: 3px; flex-shrink: 0; }"
                + ".ac-arabic {"
                + "  font-family: 'Arial', sans-serif;"
                + "  font-size: 12px;"
                + "  direction: rtl;"
                + "  unicode-bidi: embed;"
                + "  line-height: 1.3;"
                + "  margin-bottom: 1px;"
                + "}"
                + ".school-name { font-weight: bold; font-size: 13px; line-height: 1.2; }"
                + ".school-address { font-size: 9px; margin-top: 1px; margin-bottom: 4px; }"
                + ".top-row {"
                + "  display: flex;"
                + "  align-items: center;"
                + "  gap: 7px;"
                + "  margin-bottom: 3px;"
                + "  flex-shrink: 0;"
                + "}"
                + ".photo-frame {"
                + "  width: 58px;"
                + "  height: 64px;"
                + "  border: 1px solid #000;"
                + "  flex-shrink: 0;"
                + "  overflow: hidden;"
                + "  display: flex;"
                + "  align-items: center;"
                + "  justify-content: center;"
                + "  background: #ddd;"
                + "}"
                + ".photo-placeholder { font-size: 10px; color: #555; text-align: center; }"
                + ".exam-bar {"
                + "  flex: 1;"
                + "  background: #cfcfcf;"
                + "  text-align: center;"
                + "  padding: 3px 5px;"
                + "  display: flex;"
                + "  flex-direction: column;"
                + "  align-items: center;"
                + "  justify-content: center;"
                + "  gap: 2px;"
                + "}"
                + ".exam-bar-title, .exam-bar-name {"
                + "  font-weight: bold;"
                + "  font-size: 12px;"
                + "  line-height: 1.2;"
                + "  font-family: Arial, sans-serif;"
                + "}"
                + ".logo-box { width: 70px; text-align: center; flex-shrink: 0; }"
                + ".info-table-wrap { flex-shrink: 0; overflow: hidden; }"
                + ".info-table { width: 100%; border-collapse: collapse; font-size: 12px; }"
                + ".info-table td { padding: 1px 3px; vertical-align: middle; line-height: 1.35; }"
                + ".info-table td.lbl { width: 90px; font-weight: 600; white-space: nowrap; }"
                + ".info-table td.sep { width: 10px; }"
                + ".info-table td.val { overflow: hidden; white-space: nowrap; }"
                + ".info-table td.name-val { overflow: hidden; white-space: nowrap; }"
                + "b.name-normal  { font-size: 12px;  letter-spacing: normal;  word-spacing: normal;   white-space: nowrap; }"
                + "b.name-tight   { font-size: 12px;  letter-spacing: -0.4px;  word-spacing: -1px;     white-space: nowrap; }"
                + "b.name-tighter { font-size: 10px;  letter-spacing: -0.5px;  word-spacing: -1.5px;   white-space: nowrap; }"
                + "b.name-squeeze { font-size: 9px;   letter-spacing: -0.6px;  word-spacing: -2px;     white-space: nowrap; }"
                + ".roll-cell { width: 80px; vertical-align: middle; text-align: center; padding: 0 3px; }"
                + ".roll-box { border: 2px solid #000; text-align: center; }"
                + ".roll-title {"
                + "  border-bottom: 2px solid #000;"
                + "  font-weight: bold;"
                + "  font-size: 10px;"
                + "  padding: 2px;"
                + "}"
                + ".roll-number {"
                + "  font-size: 26px;"
                + "  font-weight: bold;"
                + "  padding: 3px 0;"
                + "  line-height: 1.1;"
                + "}";
    }

    // Sortable key + name lookup for a given classRoll based on the room
    // assignments of one (routine, class).
    public static class RoomAssignmentIndex {
        private final List<ExamClassRoomAssignment> sortedAssignments;

        RoomAssignmentIndex(List<ExamClassRoomAssignment> assignments) {
            this.sortedAssignments = assignments.stream()
                    .sorted(Comparator.comparingInt(a ->
                            a.getStartRoll() != null ? a.getStartRoll() : Integer.MAX_VALUE))
                    .collect(Collectors.toList());
        }

        static RoomAssignmentIndex empty() {
            return new RoomAssignmentIndex(Collections.emptyList());
        }

        public boolean isEmpty() { return sortedAssignments.isEmpty(); }

        private ExamClassRoomAssignment findFor(Integer classRoll) {
            if (classRoll == null) return null;
            for (ExamClassRoomAssignment a : sortedAssignments) {
                Integer start = a.getStartRoll();
                Integer end = a.getEndRoll();
                boolean inRange = (start == null || classRoll >= start)
                        && (end == null || classRoll <= end);
                if (inRange) return a;
            }
            return null;
        }

        public String roomNameFor(Integer classRoll) {
            ExamClassRoomAssignment a = findFor(classRoll);
            if (a == null || a.getRoom() == null) return null;
            return a.getRoom().getName();
        }

        // Sort key: startRoll of the room a student belongs to; students without
        // a room fall to the end.
        public int sortKeyFor(Integer classRoll) {
            ExamClassRoomAssignment a = findFor(classRoll);
            if (a == null || a.getStartRoll() == null) return Integer.MAX_VALUE;
            return a.getStartRoll();
        }
    }
}
