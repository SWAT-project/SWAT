package com.google.swatscope;

public class Spawner {
    public static void spawn(Runnable job) {
        Thread t = new Thread(job);
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
