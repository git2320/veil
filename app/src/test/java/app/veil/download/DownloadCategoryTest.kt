package app.veil.download

import app.veil.browser.ResourceKind
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadCategoryTest {
    @Test fun documentMimeWorksWithoutAFilenameExtension() {
        for (mime in listOf("Application/PDF; charset=binary","application/msword","text/plain; charset=UTF-8",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","application/vnd.oasis.opendocument.text")) {
            assertEquals(mime,DownloadCategory.DOCUMENT,DownloadCategory.classify(ResourceKind.OTHER,mime,"download"))
        }
    }

    @Test fun filenamesIdentifyDocumentsWithGenericContentTypes() {
        for (name in listOf("报告.PDF","预算.XLSX","Notes.docx","幻灯片.pptx","readme.txt","table.csv","book.epub")) {
            assertEquals(name,DownloadCategory.DOCUMENT,DownloadCategory.classify(ResourceKind.OTHER,"application/octet-stream",name))
        }
        assertEquals(DownloadCategory.DOCUMENT,DownloadCategory.classify(ResourceKind.OTHER,"application/zip","report.docx"))
    }

    @Test fun archivesAndExecutablesRemainOther() {
        for (name in listOf("photos.zip","backup.7z","installer.apk","program.exe","download","report.pdf.zip")) {
            assertEquals(name,DownloadCategory.OTHER,DownloadCategory.classify(ResourceKind.OTHER,"application/octet-stream",name))
        }
    }

    @Test fun knownMediaKindsKeepTheirCategory() {
        for ((kind,expected) in listOf(ResourceKind.VIDEO to DownloadCategory.VIDEO,ResourceKind.AUDIO to DownloadCategory.AUDIO,
            ResourceKind.IMAGE to DownloadCategory.IMAGE)) {
            assertEquals(expected,DownloadCategory.classify(kind,"application/octet-stream","report.pdf"))
        }
    }
}
