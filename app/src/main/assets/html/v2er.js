function addClickToImg() {
    var imgs = document.getElementsByTagName("img");
    var urls = new Array();
    for (var i = 0; i < imgs.length; i++) {
        var original = imgs[i].getAttribute('original_src');
        if (!original) continue;
        let index = urls.length;
        urls.push(original);
        imgs[i].onclick = function () {
            var bridge = window.imagelistener;
            if (!bridge) return;
            if (typeof bridge.postMessage === 'function') {
                bridge.postMessage(JSON.stringify({
                    action: 'openImage',
                    index: index,
                    imgs: urls
                }));
            }
        };
    }
}

function reloadImg(original_img, localPath) {
//    console.error(localPath);
    var imgs = document.getElementsByTagName("img");
    for (var i=0; i<imgs.length; i++) {
        if (imgs[i].getAttribute('original_src') === original_img) {
            imgs[i].setAttribute("src", localPath);
        }
    }
}

function injectOnLoad(isDark, fontSize) {
    decodeEmail();
    document.body.className += isDark ? 'dark ' : ' ';
    document.body.style.fontSize = fontSize;
}

document.addEventListener('DOMContentLoaded', function () {
    var body = document.body;
    injectOnLoad(body.getAttribute('data-dark') === 'true',
        body.getAttribute('data-font-size') || '16px');
});
