package ru.ofd.agentui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;

/** Строка списка юрлиц: галочка «собирать», название крупно, ИНН и число касс — мелко серым. */
public final class OrgItem {
    public final String inn;
    public String name;
    public int kktCount = -1;
    public boolean selected = true;

    public OrgItem(String inn, String name) {
        this.inn = inn;
        this.name = name;
    }

    public String displayName() {
        return name != null && !name.isBlank() ? name : "Название пока неизвестно";
    }

    public String details() {
        String k = kktCount < 0 ? "" : " · касс: " + kktCount;
        return "ИНН " + inn + k;
    }

    static final class Renderer extends JPanel implements ListCellRenderer<OrgItem> {
        private final JCheckBox box = new JCheckBox();
        private final JLabel title = new JLabel();
        private final JLabel sub = new JLabel();

        Renderer() {
            super(new BorderLayout(6, 0));
            JPanel text = new JPanel(new BorderLayout());
            text.setOpaque(false);
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD));
            sub.setFont(Icons.small(sub.getFont()));
            sub.setForeground(new Color(0x70, 0x70, 0x70));
            text.add(title, BorderLayout.NORTH);
            text.add(sub, BorderLayout.SOUTH);
            box.setOpaque(false);
            add(box, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
            setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends OrgItem> list, OrgItem v, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            box.setSelected(v.selected);
            title.setText(v.displayName());
            title.setForeground(v.name == null ? new Color(0x90, 0x90, 0x90) : list.getForeground());
            sub.setText(v.details());
            setBackground(isSelected ? new Color(0xE5, 0xF1, 0xFB) : list.getBackground());
            setToolTipText("ИНН " + v.inn);
            return this;
        }
    }
}
