package banking.instrumentservice.mapper;

import banking.instrumentservice.dto.request.InstrumentRequest;
import banking.instrumentservice.dto.response.InstrumentResponse;
import banking.instrumentservice.entity.Instrument;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface InstrumentMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    Instrument toEntity(InstrumentRequest request);



    InstrumentResponse toResponse(Instrument instrument);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    void updateFromRequest(InstrumentRequest request, @MappingTarget Instrument instrument);
}