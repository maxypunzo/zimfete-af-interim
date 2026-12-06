package zw.co.zimfete.afs.web;
import java.security.Principal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import zw.co.zimfete.afs.service.*;
import zw.co.zimfete.afs.repo.*;
@Controller
@RequestMapping("/receipts/{id}/survey-transfer")
public class SurveyRechannelController {
    private final ReceiptRepository receipts;
    private final ProjectRepository projects;
    private final SurveyRechannelService service;
    public SurveyRechannelController(ReceiptRepository receipts,ProjectRepository projects,SurveyRechannelService service) {
        this.receipts=receipts; this.projects=projects; this.service=service;
    }
    @GetMapping
    public String form(@PathVariable Long id,Model model) {
        var r=receipts.findById(id).orElseThrow();
        model.addAttribute("r",r);
        model.addAttribute("projects",r.getClient()==null ? java.util.List.of() : projects.findByClient(r.getClient().getId()));
        return "receipts/survey-transfer";
    }
    @PostMapping
    public String move(@PathVariable Long id,@RequestParam Long projectId,@RequestParam(defaultValue="false") boolean notDone,
            @RequestParam String reason,Principal actor,RedirectAttributes ra) {
        try { service.move(id,projectId,notDone,reason,actor.getName()); ra.addFlashAttribute("message","Unused survey receipt moved to project deposit. No new cash was recorded."); }
        catch (BusinessException e) { ra.addFlashAttribute("error",e.getMessage()); return "redirect:/receipts/"+id+"/survey-transfer"; }
        return "redirect:/receipts/"+id;
    }
}
