package com.freesia.system.file.api;

import com.freesia.system.audit.api.Creator;
import java.util.UUID;

/** Only the current image in each public brand slot can be served. Never opens private uploads. */
public interface PublicImages {
    enum Slot { logo, darkLogo, favicon, illustration, darkIllustration }
    byte[] read(UUID id);
    UUID replace(Slot slot, byte[] png, Creator creator);
    void clear(Slot slot);
}
