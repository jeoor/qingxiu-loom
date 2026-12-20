import {initImageLoading} from './image-loader.js?v=20261220b';

initImageLoading();

const search = document.querySelector("#search");
const filterStatus = document.querySelector("#filter-status");
const cards = document.querySelectorAll("main > article");

document.querySelectorAll("button[data-bg]").forEach((button) => {
    button.addEventListener("click", () => {
        document.body.dataset.bg = button.dataset.bg;
    });
});

function filterCards() {
    const query = search.value.trim().toLocaleLowerCase();
    let visible = 0;
    for (const card of cards) {
        card.hidden = !card.textContent.toLocaleLowerCase().includes(query);
        if (!card.hidden) visible += 1;
    }
    filterStatus.textContent = `显示 ${visible} / ${cards.length} 组原图与提取图`;
}

search.addEventListener("input", filterCards);
filterCards();
