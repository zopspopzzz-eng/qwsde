package csduel;

public final class Rules {
    public static final int ROUNDS = 5, WINS = 3, BUY_TICKS = 200, ROUND_TICKS = 1200;

    public enum Gun {
        PISTOL("Пистолет", 0, 24, 8, 0.025),
        SMG("ПП", 1500, 16, 4, 0.04),
        RIFLE("Винтовка", 2700, 30, 5, 0.015),
        SNIPER("Снайперка", 4750, 110, 30, 0.002);

        public final String title;
        public final int price, damage, delay;
        public final double spread;

        Gun(String title, int price, int damage, int delay, double spread) {
            this.title = title; this.price = price; this.damage = damage; this.delay = delay; this.spread = spread;
        }
    }

    /** 0 = weakest mob, 1 = pro (500+ max HP, e.g. the dragon at 200 is already near the top). */
    public static double skill(double maxHealth) {
        return Math.min(1.0, Math.sqrt(Math.max(0, maxHealth) / 200.0));
    }

    private Rules() {}
}
