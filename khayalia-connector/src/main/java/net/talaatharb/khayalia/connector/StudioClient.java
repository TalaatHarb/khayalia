package net.talaatharb.khayalia.connector;

import net.talaatharb.khayalia.api.StudioApi;
import org.springframework.cloud.openfeign.FeignClient;

@FeignClient(name = "khayalia-server", url = "${khayalia.server-url:http://127.0.0.1:8780}")
public interface StudioClient extends StudioApi {
}
