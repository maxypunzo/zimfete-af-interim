package zw.co.zimfete.afs.web;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Multipart failures happen before the upload controller is called. */
@ControllerAdvice
public class UploadExceptionHandler {
    @ExceptionHandler(MultipartException.class)
    public String failedUpload(MultipartException failure, RedirectAttributes flash) {
        flash.addFlashAttribute("error", "The file could not be uploaded. Check that it is an Excel return within the upload size limit, then choose the branch and file again. No rows from this upload were imported.");
        return "redirect:/import";
    }
}
