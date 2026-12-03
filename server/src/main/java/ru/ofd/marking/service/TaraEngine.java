package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import ru.ofd.marking.domain.entity.DraftNameRule;
import ru.ofd.marking.domain.entity.PetVolumeRule;
import ru.ofd.marking.domain.entity.ReceiptItem;
import ru.ofd.marking.domain.repo.DraftNameRuleRepository;
import ru.ofd.marking.domain.repo.PetVolumeRuleRepository;
import ru.ofd.marking.domain.tara.DraftClassifier;
import ru.ofd.marking.domain.tara.DraftRule;
import ru.ofd.marking.domain.tara.TaraLine;
import ru.ofd.marking.domain.tara.TaraOutcome;
import ru.ofd.marking.domain.tara.TaraSettings;
import ru.ofd.marking.domain.tara.VolumeCatalog;
import ru.ofd.marking.domain.tara.VolumeReconciler;
import ru.ofd.marking.domain.tara.VolumeRule;

@Service
public class TaraEngine {

    private final PetVolumeRuleRepository volumes;
    private final DraftNameRuleRepository drafts;
    private final SettingsService settings;
    private final VolumeReconciler reconciler = new VolumeReconciler();

    public TaraEngine(PetVolumeRuleRepository volumes, DraftNameRuleRepository drafts, SettingsService settings) {
        this.volumes = volumes;
        this.drafts = drafts;
        this.settings = settings;
    }

    public TaraOutcome classify(String inn, List<ReceiptItem> items) {
        List<VolumeRule> volumeRules = new ArrayList<>();
        for (PetVolumeRule rule : volumes.findAll()) {
            volumeRules.add(new VolumeRule(rule.getInn(), rule.getNameNorm(), rule.getPriceRubles(),
                    rule.getLiters(), rule.isActive()));
        }
        List<DraftRule> draftRules = new ArrayList<>();
        for (DraftNameRule rule : drafts.findAll()) {
            draftRules.add(new DraftRule(rule.getMatchKind(), rule.getPattern(), rule.getPriority(), rule.isActive()));
        }
        List<TaraLine> lines = new ArrayList<>();
        if (items != null) {
            for (ReceiptItem item : items) {
                lines.add(new TaraLine(item.getName(), item.getPriceKopecks(), item.getQuantity()));
            }
        }
        return reconciler.reconcile(inn, lines, new VolumeCatalog(volumeRules), new DraftClassifier(draftRules),
                new TaraSettings(settings.decimal("tara_tolerance_liters", "0.1"),
                        settings.flag("tara_underfill_as_ok", false)));
    }
}
