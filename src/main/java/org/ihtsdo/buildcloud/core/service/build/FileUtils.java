package org.ihtsdo.buildcloud.core.service.build;

import org.ihtsdo.buildcloud.core.service.helper.Rf2FileNameTransformation;

import java.io.File;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public class FileUtils {

    private FileUtils() {
    }

    public static File getRf2FileFromDirectory(File extractedDirectory, String fileName) {
        Rf2FileNameTransformation rf2FileNameTransformation = new Rf2FileNameTransformation();
        String targetFileNameStripped = rf2FileNameTransformation.transformFilename(fileName);
        if (!Normalizer.isNormalized(targetFileNameStripped, Normalizer.Form.NFC)) {
            targetFileNameStripped = Normalizer.normalize(targetFileNameStripped, Normalizer.Form.NFC);
        }
        String target = targetFileNameStripped;
        return getFileFromDirectory(extractedDirectory, names -> names.stream().filter(name -> name.contains(target)).findFirst());
    }

    /**
     * @param fileSelector given the NFC normalised names of the files in the directory, picks the one to return
     * @return the selected file, or null if none is selected
     */
    public static File getFileFromDirectory(File extractedDirectory, Function<Collection<String>, Optional<String>> fileSelector) {
        Map<String, File> filesByName = Arrays.stream(Objects.requireNonNull(extractedDirectory.listFiles()))
                .collect(Collectors.toMap(file -> Normalizer.normalize(file.getName(), Normalizer.Form.NFC), Function.identity(),
                        (first, second) -> first, LinkedHashMap::new));
        return fileSelector.apply(filesByName.keySet()).map(filesByName::get).orElse(null);
    }

    /**
     * @param fileSelector given the NFC normalised names of the files in the directory, picks the ones to return
     * @return the selected files, in the order picked, or an empty list if none is selected
     */
    public static List<File> getFilesFromDirectory(File extractedDirectory, Function<Collection<String>, List<String>> fileSelector) {
        Map<String, File> filesByName = Arrays.stream(Objects.requireNonNull(extractedDirectory.listFiles()))
                .collect(Collectors.toMap(file -> Normalizer.normalize(file.getName(), Normalizer.Form.NFC), Function.identity(),
                        (first, second) -> first, LinkedHashMap::new));
        return fileSelector.apply(filesByName.keySet()).stream().map(filesByName::get).toList();
    }
}
