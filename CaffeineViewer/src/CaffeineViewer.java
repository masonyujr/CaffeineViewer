import javax.swing.*;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.BasicStroke;
import java.awt.RenderingHints;
import java.awt.Point;

/**
 * CaffeineViewer.java
 *
 * Java 7 Swing program that renders a rotating schematic of caffeine
 * (1,3,7-trimethylxanthine). It draws:
 *  - A fused bicyclic xanthine core (pentagon fused to hexagon)
 *  - Two carbonyls (C=O) on the six-membered ring
 *  - Three N-methyl substituents at N1, N3, N7
 *
 * Notes:
 *  - Didactic heavy-atom layout (not a crystal structure; no explicit resonance).
 *  - Double bonds only on the two C=O groups; other ring bonds drawn single.
 *  - Hydrogens shown only on the methyl groups.
 */
public class CaffeineViewer extends JFrame {

    public CaffeineViewer() {
        super("Caffeine (schematic) — Rotating Model");

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(940, 720);
        setLocationRelativeTo(null);
        getContentPane().setLayout(new BorderLayout());

        final MoleculePanel panel = new MoleculePanel();
        getContentPane().add(panel, BorderLayout.CENTER);

        // Controls
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(new JLabel("Rotate speed:"));

        final JSlider speedSlider = new JSlider(1, 100, 30);
        speedSlider.setPreferredSize(new Dimension(220, 20));
        controls.add(speedSlider);

        final JButton pause = new JButton("Pause");
        controls.add(pause);

        pause.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (panel.isRunning()) {
                    panel.stopAnimation();
                    pause.setText("Resume");
                } else {
                    panel.startAnimation();
                    pause.setText("Pause");
                }
            }
        });

        speedSlider.addChangeListener(new ChangeListener() {
            public void stateChanged(ChangeEvent e) {
                panel.setSpeed(speedSlider.getValue());
            }
        });

        setVisible(true);
        panel.startAnimation();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                new CaffeineViewer();
            }
        });
    }

    /** Drawing & animation panel. */
    static class MoleculePanel extends JPanel {

        // Atom coordinates and labels
        private double[][] atoms;  // [index][x,y,z]
        private String[] labels;

        // Bonds and orders (1=single, 2=double)
        private int[][] bonds;
        private int[] bondOrder;

        // Animation state
        private volatile boolean running = false;
        private Thread animator;
        private double angleX = 0.0, angleY = 0.0, angleZ = 0.0;
        private int speed = 30;

        /*
         * Index map (23 atoms total):
         *
         * Bicyclic ring atoms (purine-like scaffold):
         *   0: N7    (pentagon top-left)
         *   1: C8
         *   2: N9
         *   3: C4    (shared edge with hexagon)
         *   4: N3    (shared edge with hexagon, methylated)
         *   5: C2    (carbonyl carbon)
         *   6: N1    (methylated)
         *   7: C6    (carbonyl carbon)
         *   8: C5
         *
         * Carbonyl oxygens:
         *   9:  O2  (double to C2=5)
         *   10: O6  (double to C6=7)
         *
         * N-methyl groups:
         *   11: C (on N1=6); 12,13,14: H
         *   15: C (on N3=4); 16,17,18: H
         *   19: C (on N7=0); 20,21,22: H
         */

        public MoleculePanel() {
            setBackground(Color.WHITE);
            setPreferredSize(new Dimension(820, 620));

            atoms  = new double[23][3];
            labels = new String[23];

            buildAtoms();
            buildBonds();
        }

        private void buildAtoms() {
            // Build hexagon (six-member) roughly centered; we’ll use two of its top vertices
            // as the shared edge with the pentagon above.
            Point3D[] hex = regularPolygon(6, 90.0, 0.0, 0.0, 0.0, Math.toRadians(90.0), 8.0);
            // hex[0] and hex[1] are the two upper vertices.

            // Build pentagon whose bottom edge coincides with hex[0]-hex[1]
            Point3D[] pent = regularPolygon(5, 70.0, 0.0, 110.0, 0.0, Math.toRadians(-90.0), 8.0);
            // Adjust pent so that its bottom two vertices match hex[0] and hex[1]:
            // We'll map pent[3] -> hex[0] and pent[4] -> hex[1], and keep pent[0..2] as placed.

            // Assign ring atom coordinates & labels
            // Shared edge:
            setAtom(3, hex[0], "C");  // C4
            setAtom(4, hex[1], "N");  // N3 (methylated)

            // Remaining hex vertices mapped clockwise skipping the shared edge (avoid duplicates)
            setAtom(5, hex[2], "C");  // C2 (carbonyl)
            setAtom(7, hex[3], "C");  // C6 (carbonyl)
            setAtom(8, hex[4], "C");  // C5
            setAtom(6, hex[5], "N");  // N1 (methylated)

            // Pent top vertices (not shared)
            setAtom(0, pent[0], "N"); // N7 (methylated)
            setAtom(1, pent[1], "C"); // C8
            setAtom(2, pent[2], "N"); // N9

            // Carbonyl oxygens off C2 (5) and C6 (7)
            placeOutwardDoubleO(5, 9, 32.0);  // O2
            placeOutwardDoubleO(7,10, 32.0);  // O6

            // N-methyl on N1 (6)
            placeMethyl(6, 11, 12, 13, 14, 40.0, 25.0);

            // N-methyl on N3 (4)
            placeMethyl(4, 15, 16, 17, 18, 40.0, 25.0);

            // N-methyl on N7 (0)
            placeMethyl(0, 19, 20, 21, 22, 40.0, 25.0);
        }

        /** Helper: set an atom's coordinates and label. */
        private void setAtom(int idx, Point3D p, String label) {
            atoms[idx][0] = p.x; atoms[idx][1] = p.y; atoms[idx][2] = p.z; labels[idx] = label;
        }

        /** Build a regular n-gon in XY with gentle z puckering. */
        private Point3D[] regularPolygon(int n, double radius, double cx, double cy,
                                         double cz, double startAngle, double zAlt) {
            Point3D[] pts = new Point3D[n];
            for (int i = 0; i < n; i++) {
                double th = startAngle + 2.0 * Math.PI * i / n;
                double x = cx + radius * Math.cos(th);
                double y = cy + radius * Math.sin(th);
                double z = cz + ((i % 2 == 0) ? zAlt : -zAlt);
                pts[i] = new Point3D(x,y,z);
            }
            return pts;
        }

        /** Place a carbonyl oxygen outward from ring center direction (double bond). */
        private void placeOutwardDoubleO(int cIdx, int oIdx, double dist) {
            double cx = atoms[cIdx][0], cy = atoms[cIdx][1], cz = atoms[cIdx][2];
            // Outward vector ~ from origin to the carbon's XY
            double vx = cx, vy = cy, vz = 0.0;
            double len = Math.sqrt(vx*vx + vy*vy + vz*vz); if (len == 0) len = 1;
            atoms[oIdx][0] = cx + (vx/len) * dist;
            atoms[oIdx][1] = cy + (vy/len) * dist;
            atoms[oIdx][2] = cz;
            labels[oIdx] = "O";
        }

        /** Place N–CH3: a methyl carbon and three hydrogens around it. */
        private void placeMethyl(int nIdx, int cIdx, int h1, int h2, int h3, double cDist, double hDist) {
            double nx = atoms[nIdx][0], ny = atoms[nIdx][1], nz = atoms[nIdx][2];

            // Direction roughly outward from center
            double vx = nx, vy = ny, vz = 0.0;
            double len = Math.sqrt(vx*vx + vy*vy + vz*vz); if (len == 0) len = 1;
            double cx = nx + (vx/len) * cDist;
            double cy = ny + (vy/len) * cDist;
            double cz = nz + 8.0;

            atoms[cIdx][0] = cx; atoms[cIdx][1] = cy; atoms[cIdx][2] = cz; labels[cIdx] = "C";

            // Three Hs around the methyl carbon
            double[][] dirs = new double[][] {
                {  1.0,  0.3,  0.2 },
                { -0.6,  0.9, -0.1 },
                { -0.7, -0.6, -0.4 }
            };
            int[] hs = new int[] { h1, h2, h3 };
            for (int i = 0; i < 3; i++) {
                double dx = dirs[i][0], dy = dirs[i][1], dz = dirs[i][2];
                double dlen = Math.sqrt(dx*dx + dy*dy + dz*dz); if (dlen == 0) dlen = 1;
                int hi = hs[i];
                atoms[hi][0] = cx + (dx/dlen) * hDist;
                atoms[hi][1] = cy + (dy/dlen) * hDist;
                atoms[hi][2] = cz + (dz/dlen) * hDist;
                labels[hi] = "H";
            }
        }

        private void buildBonds() {
            // Bonds:
            // Pentagon (0-1-2-3-4-0): 5
            // Hexagon (3-4 shared edge; add 4-5,5-7,7-8,8-6,6-3): 5
            // Carbonyls: 5=9, 7=10 (double): 2
            // N-methyl links: (6-11),(4-15),(0-19): 3
            // Methyl C–H: 3 groups × 3 = 9
            // Total = 5 + 5 + 2 + 3 + 9 = 24
            bonds = new int[24][2];
            bondOrder = new int[24];

            int k = 0;

            // Pentagon ring
            addBond(k++, 0,1,1);
            addBond(k++, 1,2,1);
            addBond(k++, 2,3,1);
            addBond(k++, 3,4,1);
            addBond(k++, 4,0,1);

            // Hexagon ring (skip duplicate 3-4; close via 6-3)
            addBond(k++, 4,5,1);
            addBond(k++, 5,7,1);
            addBond(k++, 7,8,1);
            addBond(k++, 8,6,1);
            addBond(k++, 6,3,1);

            // Carbonyls
            addBond(k++, 5, 9, 2);  // C2=O
            addBond(k++, 7,10, 2);  // C6=O

            // N-methyl links
            addBond(k++, 6,11,1);   // N1–CH3
            addBond(k++, 4,15,1);   // N3–CH3
            addBond(k++, 0,19,1);   // N7–CH3

            // Methyl C–H (N1)
            addBond(k++, 11,12,1);
            addBond(k++, 11,13,1);
            addBond(k++, 11,14,1);

            // Methyl C–H (N3)
            addBond(k++, 15,16,1);
            addBond(k++, 15,17,1);
            addBond(k++, 15,18,1);

            // Methyl C–H (N7)
            addBond(k++, 19,20,1);
            addBond(k++, 19,21,1);
            addBond(k++, 19,22,1);
            // k == 24
        }

        private void addBond(int idx, int a, int b, int order) {
            bonds[idx][0] = a; bonds[idx][1] = b; bondOrder[idx] = order;
        }

        // Animation controls
        public void setSpeed(int s) { this.speed = s; }
        public boolean isRunning() { return running; }

        public void startAnimation() {
            if (running) return;
            running = true;
            animator = new Thread(new Runnable() {
                public void run() {
                    long prev = System.currentTimeMillis();
                    while (running) {
                        long now = System.currentTimeMillis();
                        double dt = (now - prev) / 1000.0;
                        prev = now;

                        double dps = speed * 0.6;
                        angleY += Math.toRadians(dps * dt);
                        angleX += Math.toRadians(dps * 0.40 * dt);
                        angleZ += Math.toRadians(dps * 0.20 * dt);

                        repaint();
                        try { Thread.sleep(16); } catch (InterruptedException ex) { /* ignore */ }
                    }
                }
            });
            animator.setDaemon(true);
            animator.start();
        }

        public void stopAnimation() {
            running = false;
            if (animator != null) { animator.interrupt(); animator = null; }
        }

        // 3D rotation
        private double[] rotate(double x, double y, double z) {
            // X
            double cx = Math.cos(angleX), sx = Math.sin(angleX);
            double y1 = y * cx - z * sx;
            double z1 = y * sx + z * cx;
            double x1 = x;

            // Y
            double cy = Math.cos(angleY), sy = Math.sin(angleY);
            double x2 = x1 * cy + z1 * sy;
            double z2 = -x1 * sy + z1 * cy;
            double y2 = y1;

            // Z
            double cz = Math.cos(angleZ), sz = Math.sin(angleZ);
            double x3 = x2 * cz - y2 * sz;
            double y3 = x2 * sz + y2 * cz;
            double z3 = z2;

            return new double[] { x3, y3, z3 };
        }

        // Perspective projection
        private Point project(double x, double y, double z, int w, int h) {
            double fov = 1000.0;
            double zpos = z + 900.0;
            double sx = (x * (fov / zpos)) + w / 2.0;
            double sy = (-y * (fov / zpos)) + h / 2.0;
            return new Point((int) sx, (int) sy);
        }

        // Rendering
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth(), h = getHeight();
            int n = atoms.length;
            Point[] pts = new Point[n];
            final double[] depths = new double[n];

            // Rotate & project
            for (int i = 0; i < n; i++) {
                double[] r = rotate(atoms[i][0], atoms[i][1], atoms[i][2]);
                pts[i] = project(r[0], r[1], r[2], w, h);
                depths[i] = r[2];
            }

            // Draw bonds
            for (int i = 0; i < bonds.length; i++) {
                int a = bonds[i][0], b = bonds[i][1];
                int order = bondOrder[i];

                float thickness = (float)Math.max(1.5,
                        5.0 - (depths[a] + depths[b]) / 260.0);
                g2.setStroke(new BasicStroke(thickness, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.setColor(Color.DARK_GRAY);

                int x1 = pts[a].x, y1 = pts[a].y;
                int x2 = pts[b].x, y2 = pts[b].y;

                g2.drawLine(x1, y1, x2, y2);

                // Double bonds: draw a parallel offset line
                if (order == 2) {
                    int dx = y2 - y1;
                    int dy = x1 - x2;
                    double len = Math.sqrt(dx*dx + dy*dy);
                    if (len > 0) {
                        int ox = (int)(dx / len * 6);
                        int oy = (int)(dy / len * 6);
                        g2.drawLine(x1 + ox, y1 + oy, x2 + ox, y2 + oy);
                    }
                }
            }

            // Depth-sort atoms (farther first)
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) order[i] = new Integer(i);
            java.util.Arrays.sort(order, new java.util.Comparator<Integer>() {
                public int compare(Integer a, Integer b) {
                    double da = depths[a.intValue()], db = depths[b.intValue()];
                    if (da < db) return 1;
                    if (da > db) return -1;
                    return 0;
                }
            });

            // Draw atoms
            for (int i = 0; i < n; i++) {
                int idx = order[i].intValue();
                drawAtom(g2, pts[idx].x, pts[idx].y, depths[idx], labels[idx]);
            }

            // Legend
            g2.setColor(Color.BLACK);
            g2.setFont(new Font("SansSerif", Font.PLAIN, 12));
            g2.drawString("Caffeine (C8H10N4O2) — fused xanthine core with two carbonyls and three N–CH3 groups", 12, 18);
            g2.drawString("Didactic layout: C=O shown as double; other ring bonds single; hydrogens only on methyls.", 12, 36);
        }

        private void drawAtom(Graphics2D g2, int cx, int cy, double depth, String element) {
            int radius;
            Color fill, outline;

            if ("C".equals(element)) {
                radius = 11; fill = new Color(60,60,60); outline = new Color(10,10,10);
            } else if ("N".equals(element)) {
                radius = 12; fill = new Color(160,160,240); outline = new Color(40,40,140);
            } else if ("O".equals(element)) {
                radius = 12; fill = new Color(240,160,160); outline = new Color(140,40,40);
            } else if ("H".equals(element)) {
                radius = 8;  fill = new Color(240,240,240); outline = new Color(150,150,150);
            } else {
                radius = 10; fill = Color.LIGHT_GRAY; outline = Color.DARK_GRAY;
            }

            // Depth shading
            double z = depth;
            if (z < -700.0) z = -700.0;
            if (z > 700.0)  z = 700.0;
            double k = 1.0 - z / 1900.0;
            if (k < 0.6) k = 0.6;
            if (k > 1.2) k = 1.2;
            fill = scale(fill, k);

            int d = radius * 2;
            Ellipse2D.Double circle = new Ellipse2D.Double(cx - radius, cy - radius, d, d);

            g2.setColor(fill); g2.fill(circle);
            g2.setColor(outline);
            g2.setStroke(new BasicStroke(2.0f));
            g2.draw(circle);

            // Symbol (white on heavy atoms, black on H)
            g2.setColor("H".equals(element) ? Color.BLACK : Color.WHITE);
            g2.setFont(new Font("SansSerif", Font.BOLD, 11));
            FontMetrics fm = g2.getFontMetrics();
            int sw = fm.stringWidth(element);
            g2.drawString(element, cx - sw/2, cy + fm.getAscent()/2 - 2);
        }

        private Color scale(Color c, double k) {
            int r = (int)(c.getRed()*k), g = (int)(c.getGreen()*k), b = (int)(c.getBlue()*k);
            r = Math.max(0, Math.min(255, r));
            g = Math.max(0, Math.min(255, g));
            b = Math.max(0, Math.min(255, b));
            return new Color(r,g,b);
        }

        /** tiny 3D point helper */
        static class Point3D {
            final double x,y,z;
            Point3D(double x,double y,double z){ this.x=x; this.y=y; this.z=z; }
        }
    }
}