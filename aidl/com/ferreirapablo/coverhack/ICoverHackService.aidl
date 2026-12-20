package com.ferreirapablo.coverhack;

interface ICoverHackService {

    void destroy() = 16777114; // Destroy method defined by Shizuku server

    String exec(String command) = 1;

    void writeFile(String path, in byte[] data, boolean append) = 2;
}
