package com.finwatch.feeds;

import java.io.IOException;

public interface PublicFeed {
    byte[] fetch(String address) throws IOException, InterruptedException;
}
