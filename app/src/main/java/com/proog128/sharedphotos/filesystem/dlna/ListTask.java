package com.proog128.sharedphotos.filesystem.dlna;

import com.proog128.sharedphotos.filesystem.IListTaskListener;
import com.proog128.sharedphotos.filesystem.IListTask;
import com.proog128.sharedphotos.filesystem.ThumbnailUrl;

import org.fourthline.cling.controlpoint.ControlPoint;
import org.fourthline.cling.model.action.ActionInvocation;
import org.fourthline.cling.model.message.UpnpResponse;
import org.fourthline.cling.model.meta.Service;
import org.fourthline.cling.support.contentdirectory.callback.Browse;
import org.fourthline.cling.support.model.BrowseFlag;
import org.fourthline.cling.support.model.DIDLContent;
import org.fourthline.cling.support.model.DIDLObject;
import org.fourthline.cling.support.model.Res;
import org.fourthline.cling.support.model.SortCriterion;
import org.fourthline.cling.support.model.container.Container;
import org.fourthline.cling.support.model.item.Item;
import org.seamless.util.MimeType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ListTask implements IListTask {
    // Windows Media Player Sharing exposes its photo container under this fixed ID.
    private static final String WMP_PICTURES_ID = "APictures";

    // Substrings that identify the top-level photo container by upnp:class or title.
    // Servers name it differently ("Pictures", "Photos", "All Photos", "Camera",
    // "Изображения", "Фотографии", ...), so match on stems. Music and video
    // containers never match these.
    private static final String[] PICTURE_CLASS_HINTS = {"photo", "image"};
    private static final String[] PICTURE_TITLE_HINTS = {
            "picture", "photo", "image", "camera", "gallery",
            "фото", "изображ", "галере", "рисунк", "снимк"
    };

    private ControlPoint controlPoint_;
    private Service service_;
    private Path path_;
    private int maxResults_;
    private DlnaDevice device_;

    private IListTaskListener listener_ = null;
    private Object listenerMutex_ = new Object();

    // Device root listing kept while the redirected Pictures browse is running,
    // so that we can fall back to it if that browse fails.
    private Listing fallback_;

    private static class Listing {
        public final Path parent;
        public final List<Path> paths;
        public final int totalMatches;

        public Listing(Path parent, List<Path> paths, int totalMatches) {
            this.parent = parent;
            this.paths = paths;
            this.totalMatches = totalMatches;
        }
    }

    public ListTask(ControlPoint controlPoint, Service service, Path path, int maxResults, DlnaDevice device) {
        controlPoint_ = controlPoint;
        service_ = service;
        path_ = path;
        maxResults_ = maxResults;
        device_ = device;
    }

    @Override
    public void start(final IListTaskListener listener) {
        listener_ = listener;

        listener_.onProgressChanged(0);

        browse(path_);
    }

    @Override
    public void stop() {
        synchronized (listenerMutex_) {
            listener_ = null;
        }
    }

    private void browse(final Path path) {
        controlPoint_.execute(new Browse(service_, path.getCollectionId(), BrowseFlag.DIRECT_CHILDREN, "@childCount,dc:title,res", 0, (long)maxResults_, new SortCriterion(true, "dc:title")) {
            @Override
            public void received(ActionInvocation actionInvocation, DIDLContent didlContent) {
                ArrayList<Path> newPaths = extractPaths(didlContent);

                int numberReturned = Integer.parseInt(actionInvocation.getOutput("NumberReturned").getValue().toString());
                int totalMatches = Integer.parseInt(actionInvocation.getOutput("TotalMatches").getValue().toString());

                if(numberReturned > 0 && totalMatches == 0) {
                    // Server cannot compute totalMatches --> return -1
                    totalMatches = -1;
                }

                // The first level below a device is the file type selection
                // ("Pictures", "Video", "Audio", ...). Jump directly into the
                // photo container so that picking a server shows the pictures.
                if(path.getLength() == 1 && !containsFiles(newPaths)) {
                    Path pictures = findPicturesContainer(didlContent.getContainers());
                    if(pictures != null) {
                        fallback_ = new Listing(path, newPaths, totalMatches);
                        browse(pictures);
                        return;
                    }
                }

                deliver(path, newPaths, totalMatches);
            }

            @Override
            public void updateStatus(Status status) {
                if(status == Status.OK || status == Status.NO_CONTENT) {
                    synchronized (listenerMutex_) {
                        if(listener_ != null) {
                            listener_.onProgressChanged(100);
                        }
                    }
                }
            }

            @Override
            public void failure(ActionInvocation actionInvocation, UpnpResponse upnpResponse, String s) {
                synchronized (listenerMutex_) {
                    if(listener_ != null) {
                        listener_.onProgressChanged(100);

                        Listing fallback = fallback_;
                        fallback_ = null;

                        if(fallback != null) {
                            // The redirected Pictures browse failed, show the
                            // device root listing instead.
                            listener_.onSuccess(fallback.parent,
                                    fallback.paths.toArray(new Path[fallback.paths.size()]),
                                    fallback.totalMatches);
                        } else {
                            listener_.onError(s);
                        }
                    }
                }
            }
        });
    }

    private void deliver(Path parent, List<Path> paths, int totalMatches) {
        synchronized (listenerMutex_) {
            if(listener_ != null) {
                listener_.onProgressChanged(100);
                listener_.onSuccess(parent, paths.toArray(new Path[paths.size()]), totalMatches);
            }
        }
    }

    private ArrayList<Path> extractPaths(DIDLContent didlContent) {
        ArrayList<Path> newPaths = new ArrayList<Path>();

        for(Container container : didlContent.getContainers()) {
            newPaths.add(Path.fromContainer(container.getId(), container.getTitle()));
        }
        for(Item item : didlContent.getItems()) {
            if(item.getResources().size() < 1) {
                continue;
            }

            String urlLargeImage = "";
            ThumbnailUrl thumbnail = null;

            // Search for a thumbnail
            for(Res res : item.getResources()) {
                if(res.getProtocolInfo().getAdditionalInfo().contains("JPEG_TN")) {
                    thumbnail = new ThumbnailUrl(res.getValue(), false);
                    break;
                }
            }

            // Search for full-size image
            for(Res res : item.getResources()) {
                if(res.getProtocolInfo().getAdditionalInfo().contains("JPEG_LRG")) {
                    urlLargeImage = res.getValue();
                    break;
                }
            }

            // If full-size image was not found by protocol info, fall back to the first
            // supported resource
            if(urlLargeImage.isEmpty()) {
                for(Res res : item.getResources()) {
                    MimeType t = res.getProtocolInfo().getContentFormatMimeType();
                    if(t.getType().equals("image") && t.getSubtype().equals("jpeg")) {
                        urlLargeImage = item.getFirstResource().getValue();
                        break;
                    }
                }
            }

            // If we still have no image, skip the item
            if(urlLargeImage.isEmpty()) {
                continue;
            }

            // If thumbnail is not found, fall back to full image and try to extract it
            // from EXIF metadata.
            if(thumbnail == null) {
                thumbnail = new ThumbnailUrl(urlLargeImage, true);
            }
            newPaths.add(Path.fromItem(item.getId(), item.getTitle(), urlLargeImage, thumbnail));
        }

        return newPaths;
    }

    private static boolean containsFiles(List<Path> paths) {
        for(Path path : paths) {
            if(path.isFile()) {
                return true;
            }
        }
        return false;
    }

    // Returns the absolute path to the photo container among the top-level
    // containers of a device, or null if none can be identified.
    private Path findPicturesContainer(List<Container> containers) {
        Path titleMatch = null;

        for(Container container : containers) {
            String id = container.getId();
            if(id == null || id.isEmpty()) {
                continue;
            }

            if(id.equals(WMP_PICTURES_ID) || classIndicatesPictures(container.getClazz())
               || classesIndicatePictures(container.getSearchClasses())) {
                return (Path) path_.concat(Path.fromContainer(id, container.getTitle()));
            }

            if(titleMatch == null && titleIndicatesPictures(container.getTitle())) {
                titleMatch = (Path) path_.concat(Path.fromContainer(id, container.getTitle()));
            }
        }

        return titleMatch;
    }

    private static boolean classIndicatesPictures(DIDLObject.Class clazz) {
        if(clazz == null || clazz.getValue() == null) {
            return false;
        }
        String lower = clazz.getValue().toLowerCase(Locale.ROOT);
        for(String hint : PICTURE_CLASS_HINTS) {
            if(lower.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    private static boolean classesIndicatePictures(List<DIDLObject.Class> classes) {
        if(classes == null) {
            return false;
        }
        for(DIDLObject.Class clazz : classes) {
            if(classIndicatesPictures(clazz)) {
                return true;
            }
        }
        return false;
    }

    private static boolean titleIndicatesPictures(String title) {
        if(title == null) {
            return false;
        }
        String lower = title.toLowerCase(Locale.ROOT);
        for(String hint : PICTURE_TITLE_HINTS) {
            if(lower.contains(hint)) {
                return true;
            }
        }
        return false;
    }
}
