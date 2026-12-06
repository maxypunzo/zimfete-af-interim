package zw.co.zimfete.afs.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import zw.co.zimfete.afs.domain.Branch;
import zw.co.zimfete.afs.repo.BranchRepository;

/** Creates the operating branches; existing configuration is preserved. */
@Component
public class DataSeeder implements ApplicationRunner {
    private final BranchRepository branches;

    public DataSeeder(BranchRepository branches) {
        this.branches = branches;
    }

    @Override
    public void run(ApplicationArguments args) {
        // codes follow the existing account numbers (MRE2601ME, MDA2601ME, WED2601ME)
        seed("MRE", "Murehwa (Macheke)", "Murehwa", true);
        seed("MDA", "Marondera", "Marondera", false);
        seed("WED", "Wedza", "Hwedza", false);
        seed("MTK", "Mutoko", "Mutoko", false);
        seed("MDZ", "Mudzi", "Mudzi", false);
        seed("GMZ", "Goromonzi", "Goromonzi", false);
        seed("UMP", "UMP", "Uzumba-Maramba-Pfungwe", false);
        seed("SEK", "Seke", "Seke", false);
        seed("HRE", "Harare", "HRE", false);
        seed("MKN", "Makoni", "MKN", false);
        seed("BWY", "Bulawayo", "BWY", false);
        seed("CHY", "Chinhoyi", "CHY", false);
        seed("TSH", "Tsholotsho", "TSH", false);
        seed("KDM", "Kadoma", "KDM", false);
    }

    private void seed(String code, String name, String district, boolean hq) {
        boolean configured = branches.findByCode(code).isPresent()
                || branches.findAllByOrderByHeadOfficeDescNameAsc().stream().anyMatch(b ->
                    name.equalsIgnoreCase(b.getName()) || district.equalsIgnoreCase(b.getDistrict()));
        if (!configured) branches.save(new Branch(code, name, district, hq));
    }
}
